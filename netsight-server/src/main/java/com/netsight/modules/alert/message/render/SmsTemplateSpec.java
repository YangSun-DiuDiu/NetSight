package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 短信物理模板契约（数据驱动，来源 notification_template.render_spec_json，非代码常量，R15/D9）。
 * 结构：{"providerTemplateCode":"SMS_xxx","vars":[{"provider":"deviceName","source":"device_name","required":true}]}
 * vars 为有序数组，顺序即供应商模板变量顺序；required 是发送时必填唯一权威。
 */
public record SmsTemplateSpec(String providerTemplateCode, List<Var> vars) {

    /** 单个供应商变量映射：provider=供应商变量名，source=平台 snake_case 规范名，required=发送必填。 */
    public record Var(String provider, String source, boolean required) {
    }

    public static SmsTemplateSpec empty() {
        return new SmsTemplateSpec(null, List.of());
    }

    /** 解析模板行 render_spec_json；空白/非法 JSON/无 vars 均返回 empty，不抛异常（由调用方决定拦截口径）。 */
    public static SmsTemplateSpec from(String renderSpecJson) {
        JSONObject obj;
        try {
            // 同包复用 SpecText.parseObject：空白返回空对象，非法 JSON 抛异常由这里吞掉
            obj = SpecText.parseObject(renderSpecJson);
        } catch (Exception e) {
            return empty();
        }
        String code = obj.getStr("providerTemplateCode");
        List<Var> vars = new ArrayList<>();
        JSONArray arr = obj.getJSONArray("vars");
        if (arr != null) {
            for (Object item : arr) {
                if (!(item instanceof JSONObject v)) {
                    continue;
                }
                String provider = v.getStr("provider");
                String source = v.getStr("source");
                if (StrUtil.isNotBlank(provider) && StrUtil.isNotBlank(source)) {
                    // required 缺省/null 按 true（供应商模板变量默认必填）；仅显式 false 为可选
                    Boolean requiredFlag = v.getBool("required");
                    boolean required = requiredFlag == null || requiredFlag;
                    vars.add(new Var(provider.trim(), source.trim(), required));
                }
            }
        }
        return new SmsTemplateSpec(StrUtil.isBlank(code) ? null : code.trim(), List.copyOf(vars));
    }

    public boolean hasTemplateCode() {
        return StrUtil.isNotBlank(providerTemplateCode);
    }
}
