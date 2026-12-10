package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.NotificationTemplate;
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
 * 消息模板预览测试：成功 / 缺模板 / 待运营配置 / 渲染失败四种状态。
 */
@ExtendWith(MockitoExtension.class)
class MessageDictionaryServiceTest {

    private static final String SCENE = "device_offline";

    @Mock private MessageTemplateResolver templateResolver;
    @Mock private MessageRendererRegistry rendererRegistry;
    @Mock private NotifyChannelService notifyChannelService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MessageDictionaryService service;

    @BeforeEach
    void setUp() {
        service = new MessageDictionaryService(templateResolver, rendererRegistry,
                notifyChannelService, objectMapper);
    }

    @Test
    void previewSuccessReturnsRenderedPayload() {
        NotificationTemplate t = smsTemplate();
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(t);
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("signName", "思刊");
        when(notifyChannelService.resolveChannels(List.of(100L), 1L))
                .thenReturn(List.of(Map.of("config", cfg)));

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setBizType(SCENE);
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
        assertTrue(String.valueOf(resp.get("payloadJson")).contains("deviceName"));
    }

    @Test
    void previewMissingTemplateReturnsNotFound() {
        when(templateResolver.resolve(any(), any(), any(), any())).thenReturn(null);

        MessagePreviewRequest req = new MessagePreviewRequest();
        req.setBizType(SCENE);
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
        req.setBizType(SCENE);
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
        req.setBizType(SCENE);
        req.setChannelType("sms");

        Map<String, Object> resp = service.preview(req);

        assertEquals(false, resp.get("found"));
        assertTrue(String.valueOf(resp.get("message")).contains("渲染失败: 缺失必填字段"));
        assertFalse(String.valueOf(resp.get("message")).contains("缺模板"));
    }

    private NotificationTemplate smsTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(1L);
        t.setTemplateCode(SCENE);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 离线");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true},"
                + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\",\"required\":true},"
                + "{\"provider\":\"time\",\"source\":\"time\",\"required\":true},"
                + "{\"provider\":\"location\",\"source\":\"location\",\"required\":false},"
                + "{\"provider\":\"tenantName\",\"source\":\"tenant_name\",\"required\":false}]}");
        t.setNeedsConfig(0);
        return t;
    }
}
