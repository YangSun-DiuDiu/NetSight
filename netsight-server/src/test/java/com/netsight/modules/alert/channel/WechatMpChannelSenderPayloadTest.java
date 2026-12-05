package com.netsight.modules.alert.channel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link WechatMpChannelSender} 统一模型 payload 路径测试。
 * <ul>
 *     <li>结构化 payload（templateId + data Map）：直接用 payload 的 templateId/url/data 组包，
 *         不再走描述符渲染；</li>
 *     <li>payload 为 legacy 标记（LegacyRenderer 产物）：回落旧 {@link WechatTemplatePayload} 描述符链路，
 *         行为与改造前一致。</li>
 * </ul>
 * 生产发送器带 {@code @Profile("!dev & !test")}，这里直接实例化，不启 Spring。
 */
@ExtendWith(MockitoExtension.class)
class WechatMpChannelSenderPayloadTest {

    @Mock private WechatTokenProvider tokenProvider;
    @Mock private WechatHttpClient httpClient;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;

    private WechatMpChannelSender sender() {
        WechatTemplatePayload payload =
                new WechatTemplatePayload(JsonMapper.builder().build());
        return new WechatMpChannelSender(tokenProvider, payload, httpClient, redis);
    }

    @Test
    void unifiedPayloadSendsTemplateBodyFromPayload() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), eq("LOCK"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(1L);
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
        when(tokenProvider.getToken("app", "sec", false)).thenReturn("token");
        when(httpClient.postJson(anyString(), anyString(), any(Integer.class)))
                .thenReturn("{\"errcode\":0,\"msgid\":\"m1\"}");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", "tpl-new");
        payload.put("url", "https://www.netsightplus.cn/m/orders");
        payload.put("data", Map.of("thing2", Map.of("value", "核心交换机")));
        SendRequest req = SendRequest.builder()
                .receiverList(List.of("openid-1"))
                .channelConfig(Map.of("appId", "app", "appSecret", "sec"))
                .bizId("biz-1").tenantId(7L).contentVars(Map.of())
                .payload(payload)
                .build();

        SendResult result = sender().send(req);

        assertTrue(result.isSuccess());
        assertEquals("tpl-new", result.getTemplateId());
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(httpClient)
                .postJson(anyString(), bodyCaptor.capture(), any(Integer.class));
        String body = bodyCaptor.getValue();
        assertTrue(body.contains("tpl-new"));
        assertTrue(body.contains("https://www.netsightplus.cn/m/orders"));
        assertTrue(body.contains("核心交换机"));
    }

    @Test
    void legacyMarkerPayloadFallsBackToDescriptorRender() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), eq("LOCK"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(1L);
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
        when(tokenProvider.getToken("app", "sec", false)).thenReturn("token");
        when(httpClient.postJson(anyString(), anyString(), any(Integer.class)))
                .thenReturn("{\"errcode\":0,\"msgid\":\"m2\"}");

        // LegacyRenderer 产物：只有 legacy 标记与 contentVars，必须回落旧描述符渲染链路
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("legacy", true);
        payload.put("contentVars", Map.of());
        String descriptor = "{\"templateId\":\"tpl-old\","
                + "\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"未知设备\"}]}";
        SendRequest req = SendRequest.builder()
                .receiverList(List.of("openid-1"))
                .channelConfig(Map.of("appId", "app", "appSecret", "sec", "templateId", "tpl-old"))
                .content(descriptor)
                .contentVars(Map.of("device_name", "核心交换机-1F"))
                .bizId("biz-2").tenantId(7L)
                .payload(payload)
                .build();

        SendResult result = sender().send(req);

        assertTrue(result.isSuccess());
        assertEquals("tpl-old", result.getTemplateId());
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(httpClient)
                .postJson(anyString(), bodyCaptor.capture(), any(Integer.class));
        String body = bodyCaptor.getValue();
        assertTrue(body.contains("tpl-old"));
        assertTrue(body.contains("核心交换机-1F"));
    }

    @Test
    void jumpUrlNewKeyTakesPrecedenceOverLegacyWechatUrl() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), eq("LOCK"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(1L);
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
        when(tokenProvider.getToken("app", "sec", false)).thenReturn("token");
        when(httpClient.postJson(anyString(), anyString(), any(Integer.class)))
                .thenReturn("{\"errcode\":0,\"msgid\":\"m3\"}");

        Map<String, Object> payload = Map.of("legacy", true, "contentVars", Map.of());
        String descriptor = "{\"templateId\":\"tpl-old\","
                + "\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"未知设备\"}]}";
        SendRequest req = SendRequest.builder()
                .receiverList(List.of("openid-1"))
                .channelConfig(Map.of("appId", "app", "appSecret", "sec", "templateId", "tpl-old"))
                .content(descriptor)
                .contentVars(Map.of("device_name", "核心交换机-1F"))
                .extra(Map.of("jumpUrl", "https://new.example/m/orders",
                        "wechatUrl", "https://legacy.example/m/orders"))
                .bizId("biz-3").tenantId(7L)
                .payload(payload)
                .build();

        SendResult result = sender().send(req);

        assertTrue(result.isSuccess());
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(httpClient)
                .postJson(anyString(), bodyCaptor.capture(), any(Integer.class));
        String body = bodyCaptor.getValue();
        assertTrue(body.contains("https://new.example/m/orders"));
        assertTrue(!body.contains("https://legacy.example/m/orders"));
    }

    @Test
    void legacyWechatUrlStillWorksWhenJumpUrlAbsent() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), eq("LOCK"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(1L);
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
        when(tokenProvider.getToken("app", "sec", false)).thenReturn("token");
        when(httpClient.postJson(anyString(), anyString(), any(Integer.class)))
                .thenReturn("{\"errcode\":0,\"msgid\":\"m4\"}");

        Map<String, Object> payload = Map.of("legacy", true, "contentVars", Map.of());
        String descriptor = "{\"templateId\":\"tpl-old\","
                + "\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"未知设备\"}]}";
        SendRequest req = SendRequest.builder()
                .receiverList(List.of("openid-1"))
                .channelConfig(Map.of("appId", "app", "appSecret", "sec", "templateId", "tpl-old"))
                .content(descriptor)
                .contentVars(Map.of("device_name", "核心交换机-1F"))
                .extra(Map.of("wechatUrl", "https://legacy.example/m/orders"))
                .bizId("biz-4").tenantId(7L)
                .payload(payload)
                .build();

        SendResult result = sender().send(req);

        assertTrue(result.isSuccess());
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(httpClient)
                .postJson(anyString(), bodyCaptor.capture(), any(Integer.class));
        String body = bodyCaptor.getValue();
        assertTrue(body.contains("https://legacy.example/m/orders"));
    }
}
