package com.netsight.modules.alert.message.render;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RendererTest {

    private NotificationTemplate template(String channelType, String content, String renderSpecJson) {
        NotificationTemplate t = new NotificationTemplate();
        t.setChannelType(channelType);
        t.setContent(content);
        t.setRenderSpecJson(renderSpecJson);
        t.setSpecVersion(2);
        return t;
    }

    private static final String DEVICE_SMS_SPEC = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
            + "{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true},"
            + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\",\"required\":true},"
            + "{\"provider\":\"time\",\"source\":\"time\",\"required\":true},"
            + "{\"provider\":\"location\",\"source\":\"location\",\"required\":false},"
            + "{\"provider\":\"tenantName\",\"source\":\"tenant_name\",\"required\":false}]}";

    private static final String LOGIN_SMS_SPEC = "{\"providerTemplateCode\":\"SMS_512231197\",\"vars\":["
            + "{\"provider\":\"code\",\"source\":\"code\",\"required\":true}]}";

    // ---------- 短信 ----------

    @Test
    void smsRendererBuildsProviderParamMapFromTemplateSpec() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00")
                .build();
        Map<String, Object> cfg = Map.of("signName", "思刊");

        RenderedMessage msg = new SmsMessageRenderer()
                .render(ctx, template("sms", "设备 {{device_name}} 离线", DEVICE_SMS_SPEC), cfg);

        assertEquals("SMS_512061244", msg.getProviderTemplateCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> param = (Map<String, Object>) msg.getPayload().get("paramMap");
        assertEquals("核心交换机-1F", param.get("deviceName"));
        assertEquals("192.168.1.1", param.get("deviceIp"));
        assertEquals("2026-12-05 10:00", param.get("time"));
        // 可选变量 location/tenant_name 为空，不进 payload
        assertTrue(!param.containsKey("location") && !param.containsKey("tenantName"));
        assertTrue(msg.getMissingVars().isEmpty());
    }

    @Test
    void smsRendererUsesCodeAndVarsFromLoginTemplateSpec() {
        MessageContext ctx = MessageContext.builder("login_code", 1L, "DEV1")
                .put("code", "123456")
                .build();
        Map<String, Object> cfg = Map.of("signName", "思刊");

        RenderedMessage msg = new SmsMessageRenderer()
                .render(ctx, template("sms", "验证码 {{code}}", LOGIN_SMS_SPEC), cfg);

        assertEquals("SMS_512231197", msg.getProviderTemplateCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> param = (Map<String, Object>) msg.getPayload().get("paramMap");
        assertEquals("123456", param.get("code"));
    }

    @Test
    void smsRendererFailsWhenRequiredVarMissing() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1").build();
        Map<String, Object> cfg = Map.of("signName", "思刊");
        String spec = "{\"providerTemplateCode\":\"SMS_X\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true},"
                + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\",\"required\":true},"
                + "{\"provider\":\"time\",\"source\":\"time\",\"required\":true}]}";

        MessageRenderException ex = assertThrows(MessageRenderException.class,
                () -> new SmsMessageRenderer().render(ctx, template("sms", "x", spec), cfg));
        assertTrue(ex.getMessage().contains("device_name"));
    }

    @Test
    void smsRendererFailsWhenTemplateCodeMissing() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("device_name", "交换机").build();
        Map<String, Object> cfg = Map.of("signName", "思刊");

        MessageRenderException ex = assertThrows(MessageRenderException.class,
                () -> new SmsMessageRenderer().render(ctx, template("sms", "x", "{}"), cfg));
        assertTrue(ex.getMessage().contains("模板号未配置"));
    }

    @Test
    void smsRendererFailsWhenSignNameMissing() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("device_name", "交换机")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00")
                .build();
        Map<String, Object> cfg = Map.of();

        MessageRenderException ex = assertThrows(MessageRenderException.class,
                () -> new SmsMessageRenderer().render(ctx, template("sms", "x", DEVICE_SMS_SPEC), cfg));
        assertTrue(ex.getMessage().contains("signName"));
    }

    @Test
    void smsRendererDoesNotDeriveVarsFromChannelConfig() {
        MessageContext ctx = MessageContext.builder("unknown_biz", 1L, "X")
                .put("device_name", "交换机").build();
        Map<String, Object> cfg = Map.of("signName", "思刊",
                "templateVarNames", "deviceName,deviceIp");
        String spec = "{\"providerTemplateCode\":\"SMS_X\",\"vars\":[]}";

        RenderedMessage msg = new SmsMessageRenderer()
                .render(ctx, template("sms", "x", spec), cfg);

        @SuppressWarnings("unchecked")
        Map<String, Object> param = (Map<String, Object>) msg.getPayload().get("paramMap");
        // 变量只来自模板 spec，不从通道配置 templateVarNames 推导
        assertTrue(param.isEmpty());
    }

    // ---------- 微信 ----------

    @Test
    void wechatRendererTruncatesFieldsAndAppliesDefault() {
        String longName = "这是一段超过二十个字的设备名称用来验证截断规则是否生效".repeat(1);
        String spec = "{\"templateId\":\"TPL_WX_1\",\"urlTemplate\":\"{{jump_url}}\","
                + "\"fields\":["
                + "{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"未知设备\"},"
                + "{\"key\":\"phrase9\",\"value\":\"{{event_state}}\",\"default\":\"告警\"},"
                + "{\"key\":\"thing5\",\"value\":\"{{fault_desc}}\",\"default\":\"无描述\"}]}";
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .title("设备告警")
                .jumpUrl("/m/events/DEV1")
                .put("device_name", longName)
                .put("event_state", "critical")
                .build();

        RenderedMessage msg = new WechatMessageRenderer().render(ctx, template("wechat", "备份正文", spec));

        assertEquals("TPL_WX_1", msg.getTemplateId());
        assertEquals("/m/events/DEV1", msg.getPayload().get("url"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) msg.getPayload().get("data");
        @SuppressWarnings("unchecked")
        Map<String, Object> thing2 = (Map<String, Object>) data.get("thing2");
        assertEquals(20, thing2.get("value").toString().length());
        @SuppressWarnings("unchecked")
        Map<String, Object> phrase9 = (Map<String, Object>) data.get("phrase9");
        assertTrue(phrase9.get("value").toString().length() <= 5);
        @SuppressWarnings("unchecked")
        Map<String, Object> thing5 = (Map<String, Object>) data.get("thing5");
        assertEquals("无描述", thing5.get("value"));
    }

    @Test
    void wechatRendererFailsWhenTemplateIdMissing() {
        String spec = "{\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"x\"}]}";
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "M1").build();

        assertThrows(MessageRenderException.class,
                () -> new WechatMessageRenderer().render(ctx, template("wechat", "x", spec)));
    }

    // ---------- PushPlus ----------

    @Test
    void pushplusRendererRendersTitleAndContent() {
        String spec = "{\"titleTemplate\":\"{{scene_title}}\",\"format\":\"html\"}";
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .title("NetSight 设备告警")
                .put("device_name", "核心交换机-1F")
                .build();

        RenderedMessage msg = new PushplusMessageRenderer().render(
                ctx, template("pushplus", "设备 {{device_name}} 已离线", spec));

        assertEquals("NetSight 设备告警", msg.getTitle());
        assertEquals("设备 核心交换机-1F 已离线", msg.getContent());
        assertEquals("html", msg.getPayload().get("format"));
    }

    @Test
    void pushplusRendererFallsBackToContextTitleWhenTemplateBlank() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "M1")
                .title("手动通知").put("content", "今晚割接").build();

        RenderedMessage msg = new PushplusMessageRenderer().render(
                ctx, template("pushplus", "{{content}}", "{}"));

        assertEquals("手动通知", msg.getTitle());
        assertEquals("今晚割接", msg.getContent());
    }
}
