package com.netsight.modules.alert.channel;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AliyunSmsChannelSender} 派发路径判别测试：
 * <ul>
 *     <li>统一模型 payload（含 templateCode）：模板号/签名/参数直接取 payload，不再读 config.templateVarNames，
 *         签名缺失时回落通道实例 config.signName；</li>
 *     <li>payload 为空（旧派发链路）：模板号/签名取通道实例配置，变量仍按 templateVarNames + 小驼峰→下划线推导。</li>
 * </ul>
 * 不启动 Spring，不触达阿里云 SDK 与网络，仅断言解析后的下发三要素。
 */
class AliyunSmsChannelSenderTest {

    private final AliyunSmsChannelSender sender = new AliyunSmsChannelSender();

    @Test
    void unifiedPayloadUsesPayloadTemplateCodeSignAndParamMap() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateCode", "SMS_512231197");
        payload.put("paramMap", Map.of("code", "123456"));
        // 故意不配置 signName / templateCode / templateVarNames，断言新路径不依赖旧字段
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
    void legacyPayloadFallsBackToConfigTemplateAndSystemKeyMapping() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("accessKeyId", "ak");
        cfg.put("accessKeySecret", "sk");
        cfg.put("signName", "思刊");
        cfg.put("templateCode", "SMS_OLD");
        cfg.put("templateVarNames", "deviceName");
        // 旧链路：系统变量为下划线，小驼峰变量名经 toSystemKey 映射取值
        SendRequest req = SendRequest.builder()
                .contentVars(Map.of("device_name", "核心交换机-1F"))
                .channelConfig(cfg)
                .receiverList(List.of("13800138000"))
                .build();

        AliyunSmsChannelSender.ResolvedSms resolved = sender.resolveSms(req, cfg);

        assertEquals("SMS_OLD", resolved.templateCode());
        assertEquals("思刊", resolved.signName());
        assertTrue(resolved.templateParam().contains("\"deviceName\":\"核心交换机-1F\""));
    }
}
