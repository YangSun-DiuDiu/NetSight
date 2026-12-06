package com.netsight.modules.alert.channel;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AliyunSmsChannelSender} 下发三要素解析测试：
 * 模板号/签名/参数全部取自统一渲染产物 payload；签名缺失回落通道实例 config.signName，
 * 模板号缺失回落 config.templateCode。不启动 Spring，不触达 SDK 与网络。
 */
class AliyunSmsChannelSenderTest {

    private final AliyunSmsChannelSender sender = new AliyunSmsChannelSender();

    @Test
    void payloadTemplateCodeSignAndParamMapTakePrecedence() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateCode", "SMS_512231197");
        payload.put("paramMap", Map.of("code", "123456"));
        // 故意不配置 signName / templateCode，断言新路径不依赖旧字段
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("accessKeyId", "ak");
        cfg.put("accessKeySecret", "sk");
        SendRequest req = SendRequest.builder()
                .payload(payload)
                .channelConfig(cfg)
                .contentVars(Map.of())
                .receiverList(List.of("13800138000"))
                .build();

        AliyunSmsChannelSender.ResolvedSms resolved = sender.resolveSms(req, cfg);

        assertEquals("SMS_512231197", resolved.templateCode());
        assertTrue(resolved.templateParam().contains("\"code\":\"123456\""));

        // 签名缺失时回落通道实例 config.signName
        cfg.put("signName", "思刊");
        resolved = sender.resolveSms(req, cfg);
        assertEquals("思刊", resolved.signName());
    }

    @Test
    void missingTemplateCodeAndSignFallBackToChannelConfig() {
        SendRequest req = SendRequest.builder()
                .channelConfig(Map.of("templateCode", "SMS_OLD", "signName", "思刊"))
                .contentVars(Map.of())
                .receiverList(List.of("13800138000"))
                .build();

        AliyunSmsChannelSender.ResolvedSms resolved = sender.resolveSms(req, req.getChannelConfig());

        assertEquals("SMS_OLD", resolved.templateCode());
        assertEquals("思刊", resolved.signName());
    }
}
