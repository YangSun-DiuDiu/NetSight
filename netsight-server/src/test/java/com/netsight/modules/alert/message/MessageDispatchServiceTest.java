package com.netsight.modules.alert.message;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.netsight.common.exception.ServiceException;
import com.netsight.modules.alert.channel.ChannelRegistry;
import com.netsight.modules.alert.channel.NotificationChannelSender;
import com.netsight.modules.alert.channel.SendRequest;
import com.netsight.modules.alert.channel.SendResult;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationLogMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.render.MessageRenderException;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.PushplusMessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.message.render.SmsMessageRenderer;
import com.netsight.modules.alert.service.NotifyChannelService;
import com.netsight.modules.alert.service.NotificationContactService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MessageDispatchService} 编排链路测试：模板解析 → 渲染 → 取发送器 → 发送重试 → 日志快照。
 * 协作组件全部 Mockito mock；短信/PushPlus 成功路径使用真实渲染器。
 */
@ExtendWith(MockitoExtension.class)
class MessageDispatchServiceTest {

    private static final Long TENANT_ID = 14L;
    private static final String SCENE = "tpl_device_offline";

    @Mock private MessageTemplateResolver templateResolver;
    @Mock private MessageRendererRegistry rendererRegistry;
    @Mock private ChannelRegistry channelRegistry;
    @Mock private NotifyChannelService notifyChannelService;
    @Mock private NotificationContactService contactService;
    @Mock private NotificationLogMapper logMapper;
    @Mock private NotificationTemplateMapper templateMapper;
    @Mock private NotificationChannelSender smsSender;
    @Mock private NotificationChannelSender pushplusSender;

    /** 真实 ObjectMapper，便于断言 payloadJson / contextJson 的序列化内容。 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    private MessageDispatchService service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), NotificationTemplate.class);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), NotificationLog.class);
        service = new MessageDispatchService(
                templateResolver, rendererRegistry, channelRegistry,
                notifyChannelService, contactService, logMapper, objectMapper, templateMapper);
        ReflectionTestUtils.setField(service, "retryIntervals", "0");
        when(logMapper.insert(any(NotificationLog.class))).thenReturn(1);
        // 场景/直派链路：模板行透传后仅做基线兜底合并，mock 直接回传原行；旧链路用例不使用，故 lenient
        org.mockito.Mockito.lenient().when(templateResolver.mergeWithBaseline(any(NotificationTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void smsSuccessWritesSnapshotLogAndSendsOnce() {
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(smsTemplate());
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(12L).thirdPartyMsgId("msg-1").build());

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(100L));

        assertEquals(1, logs.size());
        NotificationLog logEntry = logs.get(0);
        assertEquals(SCENE, logEntry.getSceneCode());
        assertEquals(1, logEntry.getSuccess());
        assertTrue(logEntry.getPayloadJson().contains("templateCode"));
        assertTrue(logEntry.getPayloadJson().contains("SMS_512061244"));
        assertTrue(logEntry.getContextJson().contains("device_name"));
        assertTrue(logEntry.getContextJson().contains("核心交换机-1F"));
        verify(smsSender, times(1)).send(any(SendRequest.class));
    }

    @Test
    void missingTemplateWritesFailLogAndNeverCallsSender() {
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(null);

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(100L));

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void needsConfigTemplateSkippedAndNeverCallsSender() {
        NotificationTemplate t = smsTemplate();
        t.setNeedsConfig(1);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(t);

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(100L));

        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("模板待运营配置"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void renderExceptionWritesFailLogAndNeverCallsSender() {
        MessageRenderer throwing = new MessageRenderer() {
            @Override
            public String channelType() {
                return "sms";
            }

            @Override
            public RenderedMessage render(MessageContext c, NotificationTemplate t, Map<String, Object> channelConfig) {
                throw new MessageRenderException("渲染异常: 缺少必填字段");
            }
        };
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(smsTemplate());
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(throwing);

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(100L));

        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("渲染异常: 缺少必填字段"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void unregisteredChannelWritesFailLogAndNeverCallsSender() {
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(smsTemplate());
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenThrow(new ServiceException("通道不支持"));

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(100L));

        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("通道未注册"));
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void pushplusSuccessDispatchViaDispatch() {
        NotificationTemplate t = pushplusTemplate();
        when(notifyChannelService.resolveChannels(List.of(200L), TENANT_ID))
                .thenReturn(List.of(channel(200L, "pushplus")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "pushplus", 200L)).thenReturn(t);
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new PushplusMessageRenderer());
        when(channelRegistry.get("pushplus")).thenReturn(pushplusSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("pushplus"), any()))
                .thenReturn(List.of());
        when(pushplusSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(5L).build());

        List<NotificationLog> logs = service.dispatch(ctx(), contacts(), List.of(200L));

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getPayloadJson().contains("title"));
        verify(pushplusSender, times(1)).send(any(SendRequest.class));
    }

    @Test
    void dispatchOneReusesSingleChannelFlow() {
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(smsTemplate());
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(3L).build());

        NotificationLog logEntry = service.dispatchOne(ctx(), contacts().get(0), 100L);

        assertEquals(1, logEntry.getSuccess());
        assertEquals(SCENE, logEntry.getSceneCode());
        verify(smsSender, times(1)).send(any(SendRequest.class));
    }

    // ---------- A1 模板行透传 / A3 camelCase 只读别名 ----------

    @Test
    void contentVarsCarryCamelAliasForLegacyTemplates() {
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(templateResolver.resolve(TENANT_ID, SCENE, "sms", 100L)).thenReturn(smsTemplate());
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        MessageContext c = MessageContext.builder(SCENE, TENANT_ID, "biz-a3")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00").build();
        service.dispatch(c, contacts(), List.of(100L));

        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender).send(captor.capture());
        Map<String, Object> vars = captor.getValue().getContentVars();
        assertEquals("核心交换机-1F", vars.get("device_name"));
        assertEquals("核心交换机-1F", vars.get("deviceName"));
    }

    @Test
    void sceneRowFamilySmsMatchesInstanceAliyunSmsWithoutSecondResolve() {
        // 存量模板行 channel_type=sms，通道实例类型=aliyun_sms：族匹配通过，且不二次查询模板
        NotificationTemplate sms = smsTemplate();
        sms.setChannelType("sms");
        sms.setChannelId(100L);
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of(sms));
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "aliyun_sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("aliyun_sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        List<NotificationLog> logs = service.dispatchByScene(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    // ---------- dispatchByScene / dispatchDirect ----------

    @Test
    void dispatchBySceneSendsToAllBoundChannels() {
        NotificationTemplate sms = smsTemplate();
        sms.setChannelId(100L);
        NotificationTemplate push = pushplusTemplate();
        push.setChannelId(200L);
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of(sms, push));
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(notifyChannelService.resolveChannels(List.of(200L), TENANT_ID))
                .thenReturn(List.of(channel(200L, "pushplus")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class)))
                .thenReturn(new SmsMessageRenderer())
                .thenReturn(new PushplusMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(channelRegistry.get("pushplus")).thenReturn(pushplusSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(contactService.resolveReceiversByChannel(anyList(), eq("pushplus"), any()))
                .thenReturn(List.of());
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());
        when(pushplusSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(3L).build());

        List<NotificationLog> logs = service.dispatchByScene(ctx(), contacts());

        assertEquals(2, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        assertEquals(1, logs.get(1).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(pushplusSender, times(1)).send(any(SendRequest.class));
        // A1：场景链路模板行透传，不得再按实例类型二次查询模板
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void dispatchBySceneNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of());

        List<NotificationLog> logs = service.dispatchByScene(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(notifyChannelService, never()).resolveChannels(anyList(), eq(TENANT_ID));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchBySceneNeedsConfigTemplateNeverCallsSender() {
        NotificationTemplate t = smsTemplate();
        t.setChannelId(100L);
        t.setNeedsConfig(1);
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of(t));
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));

        List<NotificationLog> logs = service.dispatchByScene(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("模板待运营配置"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchDirectUsesExplicitReceiversWithoutContactService() {
        NotificationTemplate t = smsTemplate();
        t.setChannelId(100L);
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of(t));
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(4L).build());

        List<NotificationLog> logs = service.dispatchDirect(ctx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(contactService, never()).resolveReceiversByChannel(anyList(), anyString(), any());
        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender, times(1)).send(captor.capture());
        assertEquals(List.of("13800138000"), captor.getValue().getReceiverList());
    }

    @Test
    void dispatchDirectNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBySceneBoundChannels(TENANT_ID, SCENE)).thenReturn(List.of());

        List<NotificationLog> logs = service.dispatchDirect(ctx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    // ---------- 测试数据构造 ----------

    private MessageContext ctx() {
        return MessageContext.builder(SCENE, TENANT_ID, "biz-1")
                .title("设备告警")
                .jumpUrl("/m/events/DEV1")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00")
                .build();
    }

    private List<NotificationContact> contacts() {
        NotificationContact contact = new NotificationContact();
        contact.setId(1L);
        contact.setTenantId(TENANT_ID);
        contact.setName("张三");
        contact.setMobile("19900000009");
        contact.setStatus(1);
        return List.of(contact);
    }

    private Map<String, Object> channel(Long channelId, String channelType) {
        Map<String, Object> config = new HashMap<>();
        config.put("appId", "wxapp1");
        config.put("signName", "思刊");
        config.put("templateCode", "SMS_512061244");
        Map<String, Object> ch = new HashMap<>();
        ch.put("channelId", channelId);
        ch.put("channelType", channelType);
        ch.put("config", config);
        return ch;
    }

    private NotificationTemplate smsTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(SCENE);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 离线");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512061244\",\"signName\":\"思刊\","
                + "\"paramMap\":{\"deviceName\":\"device_name\"}}");
        t.setNeedsConfig(0);
        return t;
    }

    private NotificationTemplate pushplusTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(SCENE);
        t.setChannelType("pushplus");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 已离线");
        t.setRenderSpecJson("{\"titleTemplate\":\"{{scene_title}}\",\"format\":\"html\"}");
        t.setNeedsConfig(0);
        return t;
    }
}
