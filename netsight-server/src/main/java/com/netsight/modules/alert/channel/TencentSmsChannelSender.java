package com.netsight.modules.alert.channel;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.sms.v20210111.SmsClient;
import com.tencentcloudapi.sms.v20210111.models.SendSmsRequest;
import com.tencentcloudapi.sms.v20210111.models.SendSmsResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 腾讯云短信通道（channelType = tencent_sms）
 * config_json: {secretId, secretKey, sdkAppId, signName, region(默认ap-guangzhou)}；
 * config.templateId 仅存量过渡回落，阶段二删除。
 * 接收人：request.receiverList（手机号，+86 前缀由模板侧处理）
 */
@Slf4j
@Component
public class TencentSmsChannelSender implements NotificationChannelSender {

    @Override
    public String getChannelType() { return "tencent_sms"; }

    @Override
    public String getChannelName() { return "腾讯云短信"; }

    @Override
    public SendResult send(SendRequest request) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> cfg = request.getChannelConfig();
            if (cfg == null) return fail("未配置腾讯云短信参数", start);
            String sid = (String) cfg.get("secretId");
            String skey = (String) cfg.get("secretKey");
            String appId = (String) cfg.get("sdkAppId");
            String sign = (String) cfg.get("signName");
            String tplId = resolveTemplateId(request.getPayload(), cfg);
            String region = (String) cfg.getOrDefault("region", "ap-guangzhou");

            if (!StringUtils.hasText(sid) || !StringUtils.hasText(skey)
                    || !StringUtils.hasText(appId) || !StringUtils.hasText(sign)) {
                return fail("腾讯云短信参数不完整", start);
            }
            if (request.getReceiverList() == null || request.getReceiverList().isEmpty()) {
                return fail("短信接收手机号为空", start);
            }

            Credential cred = new Credential(sid, skey);
            ClientProfile cp = new ClientProfile();
            cp.setHttpProfile(new com.tencentcloudapi.common.profile.HttpProfile());
            SmsClient client = new SmsClient(cred, region, cp);

            SendSmsRequest req = new SendSmsRequest();
            req.setSmsSdkAppId(appId);
            req.setSignName(sign);
            req.setTemplateId(tplId);
            req.setPhoneNumberSet(request.getReceiverList().toArray(new String[0]));
            // 模板参数：取统一 payload.paramMap 的有序值（腾讯云要求数组）
            req.setTemplateParamSet(resolveParamArray(request));

            SendSmsResponse resp = client.SendSms(req);
            if (resp.getSendStatusSet() != null && resp.getSendStatusSet().length > 0) {
                String code = resp.getSendStatusSet()[0].getCode();
                if (!"Ok".equals(code)) {
                    return fail("腾讯云短信返回: " + resp.getSendStatusSet()[0].getMessage(), start);
                }
            }
            return SendResult.builder().success(true).thirdPartyMsgId("TC-" + System.currentTimeMillis())
                    .costTime(System.currentTimeMillis() - start).build();
        } catch (Exception e) {
            log.error("腾讯云短信发送失败: {}", e.getMessage(), e);
            return fail(e.getMessage(), start);
        }
    }

    /**
     * 模板号：优先取统一渲染产物 payload（providerTemplateCode / templateCode），
     * 缺失才回落通道实例 config.templateId（存量过渡，阶段二删除该回落）。
     * 包级可见，仅供单元测试断言。
     */
    String resolveTemplateId(Map<String, Object> payload, Map<String, Object> cfg) {
        String tpl = payload != null ? firstText(payload.get("providerTemplateCode"), payload.get("templateCode")) : null;
        if (!StringUtils.hasText(tpl) && cfg != null) {
            Object fallback = cfg.get("templateId");
            tpl = fallback == null ? "" : String.valueOf(fallback);
        }
        return tpl == null ? "" : tpl;
    }

    /** 模板参数：只取统一 payload.paramMap 的有序值；payload 缺失时为空数组。包级可见，仅供测试断言。 */
    String[] resolveParamArray(SendRequest request) {
        Map<String, Object> payload = request.getPayload();
        if (payload != null && payload.get("paramMap") instanceof Map<?, ?> paramMap && !paramMap.isEmpty()) {
            return paramMap.values().stream()
                    .map(v -> v == null ? "" : String.valueOf(v))
                    .toArray(String[]::new);
        }
        return new String[0];
    }

    private static String firstText(Object primary, Object fallback) {
        if (primary != null && StringUtils.hasText(String.valueOf(primary))) {
            return String.valueOf(primary);
        }
        return fallback == null ? null : String.valueOf(fallback);
    }

    @Override
    public boolean healthCheck(java.util.Map<String, Object> config) { return true; }

    private SendResult fail(String msg, long start) {
        return SendResult.builder().success(false).errorMsg(msg).costTime(System.currentTimeMillis() - start).build();
    }
}
