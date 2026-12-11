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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageDispatchServiceTest {

    private static final Long TENANT_ID = 14L;
    private static final String BIZ = "device_offline";
    private static final String LOGIN_BIZ = "login_code";

    @Mock private MessageTemplateResolver templateResolver;
    @Mock private MessageRendererRegistry rendererRegistry;
    @Mock private ChannelRegistry channelRegistry;
    @Mock private NotifyChannelService notifyChannelService;
    @Mock private NotificationContactService contactService;
    @Mock private NotificationLogMapper logMapper;
    @Mock private NotificationTemplateMapper templateMapper;
    @Mock private NotificationChannelSender smsSender;
    @Mock private NotificationChannelSender pushplusSender;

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
        // lenient：null ctx 等提前返回用例不写日志，严格模式下 setUp 桩会报 UnnecessaryStubbing
        lenient().when(logMapper.insert(any(NotificationLog.class))).thenReturn(1);
        lenient().when(templateResolver.mergeWithBaseline(any(NotificationTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    // ---------- dispatchByBizType：按业务编码取本租户唯一绑实例模板行 ----------

    @Test
    void dispatchByBizTypeSendsSingleBoundChannel() {
        NotificationTemplate sms = smsTemplate();
        sms.setChannelId(100L);
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(sms);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void dispatchByBizTypeFamilySmsMatchesAliyunSmsInstance() {
        NotificationTemplate sms = smsTemplate();
        sms.setChannelType("sms");
        sms.setChannelId(100L);
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(sms);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "aliyun_sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("aliyun_sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void dispatchByBizTypeNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(null);

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        // channel_type 列 NOT NULL 无默认值：缺模板失败日志必须落 "none" 占位，不能为 null 导致 INSERT 失败
        assertEquals("none", logs.get(0).getChannelType());
        verify(notifyChannelService, never()).resolveChannels(anyList(), eq(TENANT_ID));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchByBizTypeNeedsConfigTemplateNeverCallsSender() {
        NotificationTemplate t = smsTemplate();
        t.setChannelId(100L);
        t.setNeedsConfig(1);
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(t);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("模板待运营配置"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    // ---------- dispatchWithTemplate：事件中心按规则模板行单次派发 ----------

    @Test
    void dispatchWithTemplateSendsGivenTemplateOnce() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "aliyun_sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("aliyun_sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(1L).build());

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateMapper, never()).selectBoundTemplate(anyLong(), anyString());
    }

    @Test
    void dispatchWithTemplateRejectsUnboundTemplate() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(null);

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(notifyChannelService, never()).resolveChannels(anyList(), anyLong());
        verifyNoInteractions(smsSender);
    }

    @Test
    void dispatchWithTemplateRejectsFamilyMismatch() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L); // 模板族 sms，实例却是 pushplus
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "pushplus")));

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("不一致"));
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateRenderExceptionWritesFailLog() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        MessageRenderer throwing = new MessageRenderer() {
            @Override public String channelType() { return "sms"; }
            @Override public RenderedMessage render(MessageContext c, NotificationTemplate t,
                                                    Map<String, Object> channelConfig) {
                throw new MessageRenderException("渲染异常: 缺少必填字段");
            }
        };
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(throwing);

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("渲染异常"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateUnregisteredChannelWritesFailLog() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenThrow(new ServiceException("通道不支持"));

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("通道未注册"));
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplatePushplusSuccess() {
        NotificationTemplate tpl = pushplusTemplate();
        tpl.setChannelId(200L);
        when(notifyChannelService.resolveChannels(List.of(200L), TENANT_ID))
                .thenReturn(List.of(channel(200L, "pushplus")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new PushplusMessageRenderer());
        when(channelRegistry.get("pushplus")).thenReturn(pushplusSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("pushplus"), any()))
                .thenReturn(List.of());
        when(pushplusSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(5L).build());

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(pushplusSender, times(1)).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateNullCtxReturnsEmpty() {
        List<NotificationLog> logs = service.dispatchWithTemplate(null, smsTemplate(), contacts());
        assertTrue(logs.isEmpty());
    }

    // ---------- dispatchDirect：登录验证码等显式接收人入口 ----------

    @Test
    void dispatchDirectUsesExplicitReceiversWithoutContactService() {
        NotificationTemplate t = loginTemplate();
        t.setChannelId(100L);
        when(templateMapper.selectBoundTemplate(TENANT_ID, LOGIN_BIZ)).thenReturn(t);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(4L).build());

        List<NotificationLog> logs = service.dispatchDirect(loginCtx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(contactService, never()).resolveReceiversByChannel(anyList(), anyString(), any());
        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender, times(1)).send(captor.capture());
        assertEquals(List.of("13800138000"), captor.getValue().getReceiverList());
    }

    @Test
    void dispatchDirectNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBoundTemplate(TENANT_ID, LOGIN_BIZ)).thenReturn(null);

        List<NotificationLog> logs = service.dispatchDirect(loginCtx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    // ---------- 变量 camelCase 只读别名 ----------

    @Test
    void contentVarsCarryCamelAliasForLegacyTemplates() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        MessageContext c = MessageContext.builder(BIZ, TENANT_ID, "biz-a3")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00").build();
        service.dispatchWithTemplate(c, tpl, contacts());

        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender).send(captor.capture());
        Map<String, Object> vars = captor.getValue().getContentVars();
        assertEquals("核心交换机-1F", vars.get("device_name"));
        assertEquals("核心交换机-1F", vars.get("deviceName"));
    }

    @Test
    void dispatchWithTemplatePersistsEventAndRuleSnapshotOnLog() {
        // T21 冒烟修复：事件驱动链路必须把事件ID/原始事件类型/命中规则快照写入发送日志（spec §3.4）
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        MessageContext c = MessageContext.builder(BIZ, TENANT_ID, "biz-snap-1")
                .eventId(88L)
                .eventType("gateway_offline")
                .ruleId(7L)
                .ruleName("离线告警")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-11 09:00:00")
                .build();

        List<NotificationLog> logs = service.dispatchWithTemplate(c, tpl, contacts());

        assertEquals(1, logs.size());
        NotificationLog log = logs.get(0);
        assertEquals(88L, log.getEventId());
        assertEquals("gateway_offline", log.getEventType());
        assertEquals(7L, log.getRuleId());
        assertEquals("离线告警", log.getRuleName());
        assertEquals(BIZ, log.getBizType());
    }

    @Test
    void dispatchDirectWithoutEventSnapshotLeavesSnapshotNull() {
        // 登录验证码等非事件链路：无事件/规则快照，字段保持 null（不伪造）
        when(templateMapper.selectBoundTemplate(TENANT_ID, LOGIN_BIZ)).thenReturn(null);

        List<NotificationLog> logs = service.dispatchDirect(loginCtx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        NotificationLog log = logs.get(0);
        assertEquals(null, log.getEventId());
        assertEquals(null, log.getEventType());
        assertEquals(null, log.getRuleId());
        assertEquals(null, log.getRuleName());
        assertEquals(LOGIN_BIZ, log.getBizType());
    }

    // ---------- 测试数据构造 ----------

    private MessageContext ctx() {
        return MessageContext.builder(BIZ, TENANT_ID, "biz-1")
                .title("设备告警")
                .jumpUrl("/m/events/DEV1")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00")
                .build();
    }

    private MessageContext loginCtx() {
        return MessageContext.builder(LOGIN_BIZ, TENANT_ID, "sms-login-1")
                .put("code", "123456")
                .put("expire_minutes", "5")
                .put("phone_masked", "138****8000")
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
        Map<String, Object> ch = new HashMap<>();
        ch.put("channelId", channelId);
        ch.put("channelType", channelType);
        ch.put("config", config);
        return ch;
    }

    private NotificationTemplate smsTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(BIZ);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 离线");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512061244\","
                + "\"vars\":[{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true}]}");
        t.setNeedsConfig(0);
        return t;
    }

    private NotificationTemplate loginTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(LOGIN_BIZ);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("验证码 {{code}}，5 分钟内有效");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512231197\","
                + "\"vars\":[{\"provider\":\"code\",\"source\":\"code\",\"required\":true}]}");
        t.setNeedsConfig(0);
        return t;
    }

    private NotificationTemplate pushplusTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(BIZ);
        t.setChannelType("pushplus");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 已离线");
        t.setRenderSpecJson("{\"titleTemplate\":\"{{scene_title}}\",\"format\":\"html\"}");
        t.setNeedsConfig(0);
        return t;
    }
}
