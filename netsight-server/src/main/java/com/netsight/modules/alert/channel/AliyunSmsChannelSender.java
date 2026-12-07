package com.netsight.modules.alert.channel;

import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsRequest;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.teaopenapi.models.Config;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 阿里云短信通道（channelType = aliyun_sms）
 * config_json: {accessKeyId, accessKeySecret, signName, regionId(默认cn-hangzhou)}；
 * config.templateCode 仅存量过渡回落，阶段二删除。
 * 接收人：request.receiverList（手机号，逗号分隔）
 *
 * <p>统一模型路径：模板号/签名/参数全部取自渲染产物 payload，paramMap 已是「供应商变量名 → 值」映射，
 * 不再做小驼峰→下划线推导；签名缺失时回落通道实例 config.signName，模板号缺失时过渡回落 config.templateCode。
 */
@Slf4j
@Component
public class AliyunSmsChannelSender implements NotificationChannelSender {

    @Override
    public String getChannelType() {
        return "aliyun_sms";
    }

    @Override
    public String getChannelName() {
        return "阿里云短信";
    }

    @Override
    public SendResult send(SendRequest request) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> cfg = request.getChannelConfig();
            if (cfg == null) {
                return fail("未配置阿里云短信参数", start);
            }
            String ak = text(cfg.get("accessKeyId"));
            String sk = text(cfg.get("accessKeySecret"));
            String region = text(cfg.getOrDefault("regionId", "cn-hangzhou"));
            if (request.getReceiverList() == null || request.getReceiverList().isEmpty()) {
                return fail("短信接收手机号为空", start);
            }

            ResolvedSms resolved = resolveSms(request, cfg);
            if (!StringUtils.hasText(ak) || !StringUtils.hasText(sk)
                    || !StringUtils.hasText(resolved.signName())
                    || !StringUtils.hasText(resolved.templateCode())) {
                return fail("阿里云短信参数不完整", start);
            }

            // 优先使用实例配置的 endpoint（全国统一 dysmsapi.aliyuncs.com），未配置时兜底
            String endpoint = text(cfg.getOrDefault("endpoint", "dysmsapi.aliyuncs.com"));
            Config config = new Config()
                    .setAccessKeyId(ak)
                    .setAccessKeySecret(sk)
                    .setEndpoint(endpoint)
                    .setRegionId(region);
            Client client = new Client(config);

            String phones = String.join(",", request.getReceiverList());
            SendSmsRequest req = new SendSmsRequest()
                    .setPhoneNumbers(phones)
                    .setSignName(resolved.signName())
                    .setTemplateCode(resolved.templateCode())
                    .setTemplateParam(resolved.templateParam());

            SendSmsResponse resp = client.sendSms(req);
            String code = resp.getBody().getCode();
            if (!"OK".equals(code)) {
                return fail("阿里云短信返回: " + resp.getBody().getMessage(), start);
            }
            return SendResult.builder().success(true).thirdPartyMsgId(resp.getBody().getBizId())
                    .costTime(System.currentTimeMillis() - start).build();
        } catch (Exception e) {
            log.error("阿里云短信发送失败: {}", e.getMessage(), e);
            return fail(e.getMessage(), start);
        }
    }

    /**
     * 解析短信下发三要素（模板号、签名、模板参数 JSON）。
     * 包级可见，仅供单元测试断言下发三要素。
     */
    ResolvedSms resolveSms(SendRequest request, Map<String, Object> cfg) {
        Map<String, Object> p = request.getPayload();
        String tpl = p != null ? text(p.get("templateCode")) : null;
        // 模板号过渡回落通道实例 config.templateCode
        if (!StringUtils.hasText(tpl)) {
            tpl = text(cfg.get("templateCode"));
        }
        String sign = p != null ? text(p.get("signName")) : null;
        // 签名缺失时回落通道实例 config.signName
        if (!StringUtils.hasText(sign)) {
            sign = text(cfg.get("signName"));
        }
        Map<?, ?> paramMap = p != null && p.get("paramMap") instanceof Map<?, ?> m ? m : Map.of();
        return new ResolvedSms(tpl, sign, buildParamJson(paramMap));
    }

    /** 统一模型 paramMap（供应商变量名 → 值）直接序列化为阿里云模板参数 JSON，不再做命名推导。 */
    private String buildParamJson(Map<?, ?> paramMap) {
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<?, ?> e : paramMap.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            Object val = e.getValue();
            sb.append("\"").append(String.valueOf(e.getKey())).append("\":\"")
                    .append(String.valueOf(val == null ? "" : val).replace("\"", "'")).append("\",");
        }
        if (sb.length() > 1) {
            sb.setLength(sb.length() - 1);
        }
        sb.append("}");
        return sb.toString();
    }

    @Override
    public boolean healthCheck(java.util.Map<String, Object> config) {
        return true;
    }

    private SendResult fail(String msg, long start) {
        return SendResult.builder().success(false).errorMsg(msg).costTime(System.currentTimeMillis() - start).build();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /** 短信下发三要素快照（包级可见，仅供单元测试断言）。 */
    record ResolvedSms(String templateCode, String signName, String templateParam) {
    }
}
