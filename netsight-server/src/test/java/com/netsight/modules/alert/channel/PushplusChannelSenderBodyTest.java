package com.netsight.modules.alert.channel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PushplusChannelSender} 统一模型 payload 路径测试。
 * <ul>
 *     <li>结构化 payload：标题/正文/模板格式直接取 payload，不再拼 titlePrefix 前缀与默认告警文案；</li>
 *     <li>payload 为空或 legacy 标记：回落旧链路，标题仍带前缀与默认「NetSight 设备告警」文案。</li>
 * </ul>
 * 生产发送器带 {@code @Profile("!dev & !test")}，这里直接实例化；不触达 HTTP 与租户/网关 Mapper。
 */
class PushplusChannelSenderBodyTest {

    private PushplusChannelSender sender;

    @BeforeEach
    void setUp() {
        // 三个依赖在本测试不解析 Token（Token 由 send() 传入 body 构建），置 null 即可
        sender = new PushplusChannelSender(null, null, null);
        ReflectionTestUtils.setField(sender, "titlePrefix", "【运维告警】");
    }

    @Test
    void unifiedPayloadUsesPayloadTitleContentAndFormat() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", "设备离线告警");
        payload.put("content", "核心交换机已离线");
        payload.put("format", "markdown");
        SendRequest req = SendRequest.builder()
                .channelConfig(Map.of("token", "tok"))
                .tenantId(7L)
                .payload(payload)
                .build();

        Map<String, Object> body = sender.buildBody(req, "tok");

        assertEquals("设备离线告警", body.get("title"));
        assertEquals("核心交换机已离线", body.get("content"));
        assertEquals("markdown", body.get("template"));
        assertEquals("tok", body.get("token"));
    }

    @Test
    void legacyPayloadKeepsPrefixAndDefaultTitle() {
        SendRequest req = SendRequest.builder()
                .channelConfig(Map.of("token", "tok"))
                .content("旧正文")
                .extra(Map.of())
                .tenantId(7L)
                .build();

        Map<String, Object> body = sender.buildBody(req, "tok");

        String title = String.valueOf(body.get("title"));
        assertTrue(title.startsWith("【运维告警】"));
        assertTrue(title.contains("NetSight 设备告警"));
        assertEquals("旧正文", body.get("content"));
        assertEquals("html", body.get("template"));
    }
}
