package com.netsight.modules.alert.channel;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link TencentSmsChannelSender} 下发三要素解析测试：
 * 模板号优先取统一渲染产物 payload（providerTemplateCode / templateCode），缺失才回落通道实例
 * config.templateId；模板参数只取自 payload.paramMap 有序值，不再回落旧 contentVars。
 * 不启动 Spring，不触达 SDK 与网络。
 */
class TencentSmsChannelSenderTest {

    private final TencentSmsChannelSender sender = new TencentSmsChannelSender();

    @Test
    void payloadTemplateIdTakesPrecedenceOverChannelConfig() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("providerTemplateCode", "SMS_PAYLOAD");
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("templateId", "SMS_OLD");

        assertEquals("SMS_PAYLOAD", sender.resolveTemplateId(payload, cfg));
    }

    @Test
    void templateIdFallsBackToChannelConfigWhenPayloadAbsent() {
        Map<String, Object> cfg = Map.of("templateId", "SMS_OLD");

        assertEquals("SMS_OLD", sender.resolveTemplateId(null, cfg));
    }

    @Test
    void paramArrayComesFromPayloadParamMapInOrderAndIgnoresContentVars() {
        Map<String, Object> paramMap = new LinkedHashMap<>();
        paramMap.put("a", "1");
        paramMap.put("b", "2");
        SendRequest req = SendRequest.builder()
                .payload(Map.of("paramMap", paramMap))
                .contentVars(Map.of("ignored", "x"))
                .receiverList(List.of("13800138000"))
                .build();

        assertArrayEquals(new String[]{"1", "2"}, sender.resolveParamArray(req));
    }

    @Test
    void emptyParamArrayWhenPayloadParamMapAbsent() {
        SendRequest req = SendRequest.builder()
                .contentVars(Map.of("ignored", "x"))
                .receiverList(List.of("13800138000"))
                .build();

        assertArrayEquals(new String[0], sender.resolveParamArray(req));
    }
}
