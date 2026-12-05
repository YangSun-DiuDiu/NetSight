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
 * config_json: {accessKeyId, accessKeySecret, signName, templateCode,
 * regionId(默认cn-hangzhou)}
 * 接收人：request.receiverList（手机号，逗号分隔）
 *
 * <p>统一模型路径：payload 携带非空 templateCode 时，模板号/签名/参数直接取渲染产物 payload，
 * paramMap 已是「供应商变量名 → 值」映射，不再做小驼峰→下划线推导；签名缺失时回落通道实例 config.signName。
 * payload 为空或携带 legacy 标记时回落旧派发链路（templateVarNames + toSystemKey）。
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
     * 统一模型 payload 命中时直接取 payload；否则回落旧派发链路。
     * 包级可见，仅供单元测试断言下发三要素。
     */
    ResolvedSms resolveSms(SendRequest request, Map<String, Object> cfg) {
        if (isUnifiedPayload(request.getPayload())) {
            Map<String, Object> p = request.getPayload();
            String tpl = text(p.get("templateCode"));
            String sign = text(p.get("signName"));
            // 签名缺失时回落通道实例 config.signName
            if (!StringUtils.hasText(sign)) {
                sign = text(cfg.get("signName"));
            }
            Map<?, ?> paramMap = p.get("paramMap") instanceof Map<?, ?> m ? m : Map.of();
            return new ResolvedSms(tpl, sign, buildParamJson(paramMap));
        }
        // 仅旧派发链路使用：模板号/签名取实例配置，变量按 templateVarNames + 小驼峰→下划线推导
        return new ResolvedSms(
                text(cfg.get("templateCode")),
                text(cfg.get("signName")),
                buildTemplateParamLegacy(request));
    }

    /** 统一模型判别：payload 含非空供应商模板号 templateCode 即走新路径；空/legacy 标记回落旧逻辑。 */
    private boolean isUnifiedPayload(Map<String, Object> payload) {
        return payload != null && StringUtils.hasText(text(payload.get("templateCode")));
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

    /**
     * 构造阿里云短信模板参数（JSON）——仅旧派发链路使用。
     * 规则：实例配置 config.templateVarNames 指定该阿里云模板需要哪些变量（逗号分隔，小驼峰，如
     * "deviceName,deviceIp,time"）；未配置时默认 "code"（兼容验证码模板）。变量名自动映射到系统变量
     * （deviceName→device_name 等），从 contentVars 取值。
     * 阿里云模板变量一般为小驼峰（${deviceName}），系统变量为下划线（device_name）。
     */
    private String buildTemplateParamLegacy(SendRequest request) {
        Map<String, Object> cfg = request.getChannelConfig();// 获取ChannelConfig的内容
        Map<String, Object> vars = request.getContentVars();// 获取ContentVars的内容，下划线变量名
        // 默认 code（验证码模板）；通知模板在实例配置里配 templateVarNames
        String varNames = (cfg != null && cfg.get("templateVarNames") != null)
                ? String.valueOf(cfg.get("templateVarNames"))
                : "code";
        String[] names = varNames.split(",");
        StringBuilder sb = new StringBuilder("{");
        for (String name : names) {
            String varName = name.trim();// 移除字符串首尾两端的 ASCII 空白字符，中间空白保留
            if (varName.isEmpty())
                continue;
            /* 阿里云小驼峰变量名 → 系统下划线变量名（仅旧派发链路使用） */
            String sysKey = toSystemKey(varName);
            /**
             * 如果ContentVars的内容不为空，并且在map中存在通过模板变量转换过来的变量名为key的数据
             * 取不到/map为空时，默认返回空字符串，""
             */
            Object val = (vars != null && vars.get(sysKey) != null) ? vars.get(sysKey) : "";
            sb.append("\"").append(varName).append("\":\"").append(String.valueOf(val).replace("\"", "'"))
                    .append("\",");
        }
        if (sb.length() > 1)
            sb.setLength(sb.length() - 1);
        sb.append("}");
        return sb.toString();
    }

    /** 阿里云小驼峰变量名 → 系统下划线变量名（仅旧派发链路使用）。 */
    private String toSystemKey(String varName) {
        switch (varName) {
            case "code":
                return "code";
            case "deviceName":
                return "device_name";
            case "deviceIp":
                return "device_ip";
            case "deviceType":
                return "device_type";
            case "time":
                return "time";
            case "location":
                return "location";
            case "tenantName":
                return "tenant_name";
            case "severity":
                return "severity";
            default:
                return varName;
        }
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
