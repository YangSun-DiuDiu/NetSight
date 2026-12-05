package com.netsight.modules.alert.message.render;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.netsight.modules.alert.message.MessageContext;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模板占位符与 render_spec_json 解析工具。
 */
public final class SpecText {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_]+)\\s*\\}\\}");

    private SpecText() {
    }

    /** 解析 render_spec_json 为 JSON 对象；空串返回空对象。 */
    public static JSONObject parseObject(String json) {
        if (json == null || json.isBlank()) {
            return new JSONObject();
        }
        return JSONUtil.parseObj(json);
    }

    /** 渲染模板字符串；未命中变量替换为空串。 */
    public static String render(String template, MessageContext ctx) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = ctx.getVar(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 若表达式为单个 {{var}}，返回规范变量名；否则返回 null。 */
    public static String extractVar(String expr) {
        if (expr == null) {
            return null;
        }
        Matcher m = PLACEHOLDER.matcher(expr.trim());
        if (m.matches()) {
            return m.group(1);
        }
        return null;
    }
}
