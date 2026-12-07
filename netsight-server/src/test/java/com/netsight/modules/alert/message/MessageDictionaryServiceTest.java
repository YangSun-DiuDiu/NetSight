package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.MessageScene;
import com.netsight.modules.alert.entity.MessageVariable;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.MessageSceneMapper;
import com.netsight.modules.alert.mapper.MessageVariableMapper;
import com.netsight.modules.alert.message.render.MessageRenderException;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.message.render.SmsMessageRenderer;
import com.netsight.modules.alert.service.NotifyChannelService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 消息变量字典合并与模板预览测试。
 * <ul>
 *     <li>变量合并顺序：'*' 公共 → 场景变量组 → 场景编码本身，按 varName 去重保序、sortNo 升序；</li>
 *     <li>预览四种状态：成功 / 缺模板 / 待运营配置 / 渲染失败。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class MessageDictionaryServiceTest {

    private static final String SCENE = "tpl_device_offline";

    @Mock private MessageSceneMapper sceneMapper;
    @Mock private MessageVariableMapper variableMapper;
    @Mock private MessageTemplateResolver templateResolver;
    @Mock private MessageRendererRegistry rendererRegistry;
    @Mock private NotifyChannelService notifyChannelService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MessageDictionaryService service;

    @BeforeEach
    void setUp() {
        service = new MessageDictionaryService(sceneMapper, variableMapper, templateResolver,
                rendererRegistry, notifyChannelService, objectMapper);
    }

    @Test
    void registryOverlayDrivesVarsOrderAndRequiredForSmsScene() {
        MessageScene scene = new MessageScene();
        scene.setSceneCode(SCENE);
        scene.setVarGroup("device");
        when(sceneMapper.selectById(SCENE)).thenReturn(scene);

        // DB 字典：device_name 带示例/说明用于回填；severity 为 DB 独有变量，注册表未声明应被排除
        MessageVariable publicVar = var("device_name", "*", 1);
        publicVar.setExample("核心交换机-1F");
        publicVar.setDescription("设备名称");
        publicVar.setVarType("string");
        MessageVariable groupVar = var("location", "device", 1);
        MessageVariable sceneVar = var("device_ip", SCENE, 1);
        MessageVariable dbOnly = var("severity", SCENE, 9);
        when(variableMapper.selectList(any()))
                .thenReturn(List.of(publicVar))
                .thenReturn(List.of(groupVar))
                .thenReturn(List.of(sceneVar, dbOnly));

        List<MessageVariable> result = service.listVariables(SCENE);

        List<String> names = result.stream().map(MessageVariable::getVarName).toList();
        // 顺序、变量集合以注册表条目为准；DB 独有 severity 不展示
        assertEquals(List.of("device_name", "device_ip", "time", "location", "tenant_name"), names);
        // 必填标记以注册表为准
        assertEquals(1, result.get(0).getRequired());
        assertEquals(1, result.get(1).getRequired());
        assertEquals(1, result.get(2).getRequired());
        assertEquals(0, result.get(3).getRequired());
        assertEquals(0, result.get(4).getRequired());
        // DB 示例/说明/类型回填到注册表骨架变量
        assertEquals("核心交换机-1F", result.get(0).getExample());
        assertEquals("设备名称", result.get(0).getDescription());
        assertEquals("string", result.get(0).getVarType());
        assertTrue(result.stream().allMatch(v -> "registry".equals(v.getSourceOf())));
    }

    @Test
    void variablesMergedFromDbForUnregisteredScene() {
        when(sceneMapper.selectById("tpl_wechat_demo")).thenReturn(null);
        MessageVariable publicVar = var("scene_title", "*", 1);
        when(variableMapper.selectList(any())).thenReturn(List.of(publicVar));

        List<MessageVariable> result = service.listVariables("tpl_wechat_demo");

        assertEquals(List.of("scene_title"),
                result.stream().map(MessageVariable::getVarName).toList());
    }

    @Test
    void previewSuccessReturnsRenderedPayload() {
        NotificationTemplate t = smsTemplate();
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(t);
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("signName", "思刊");
        cfg.put("templateCode", "SMS_512061244");
        when(notifyChannelService.resolveChannels(List.of(100L), 1L))
                .thenReturn(List.of(Map.of("config", cfg)));

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setSceneCode(SCENE);
        req.setChannelType("sms");
        req.setChannelId(100L);
        req.setVars(Map.of("device_name", "核心交换机-1F", "device_ip", "192.168.1.1",
                "time", "2026-12-05 10:00"));

        Map<String, Object> resp = service.preview(req);

        assertEquals(true, resp.get("found"));
        assertEquals("SMS_512061244", resp.get("providerTemplateCode"));
        assertEquals(2, resp.get("specVersion"));
        assertTrue(String.valueOf(resp.get("content")).contains("核心交换机-1F"));
        assertTrue(String.valueOf(resp.get("payloadJson")).contains("templateCode"));
    }

    @Test
    void previewMissingTemplateReturnsNotFound() {
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(null);

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setSceneCode(SCENE);
        req.setChannelType("sms");

        Map<String, Object> resp = service.preview(req);

        assertEquals(false, resp.get("found"));
        assertTrue(String.valueOf(resp.get("message")).contains("缺模板"));
    }

    @Test
    void previewNeedsConfigReturnsPendingConfig() {
        NotificationTemplate t = smsTemplate();
        t.setNeedsConfig(1);
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(t);

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setSceneCode(SCENE);
        req.setChannelType("sms");

        Map<String, Object> resp = service.preview(req);

        assertEquals(false, resp.get("found"));
        assertTrue(String.valueOf(resp.get("message")).contains("模板待运营配置"));
    }

    @Test
    void previewRenderFailureReturnsRenderFailed() {
        NotificationTemplate t = smsTemplate();
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(t);
        MessageRenderer throwing = new MessageRenderer() {
            @Override
            public String channelType() {
                return "sms";
            }

            @Override
            public RenderedMessage render(MessageContext c, NotificationTemplate template, Map<String, Object> channelConfig) {
                throw new MessageRenderException("缺失必填字段");
            }
        };
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(throwing);

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setSceneCode(SCENE);
        req.setChannelType("sms");

        Map<String, Object> resp = service.preview(req);

        assertEquals(false, resp.get("found"));
        assertTrue(String.valueOf(resp.get("message")).contains("渲染失败: 缺失必填字段"));
        assertFalse(String.valueOf(resp.get("message")).contains("缺模板"));
    }

    private MessageVariable var(String name, String sceneCode, int sortNo) {
        MessageVariable v = new MessageVariable();
        v.setVarName(name);
        v.setSceneCode(sceneCode);
        v.setSortNo(sortNo);
        return v;
    }

    private NotificationTemplate smsTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(1L);
        t.setTemplateCode(SCENE);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 离线");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512061244\",\"signName\":\"思刊\","
                + "\"paramMap\":{\"deviceName\":\"device_name\"}}");
        t.setNeedsConfig(0);
        return t;
    }
}
