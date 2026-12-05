package com.netsight.modules.alert.message;

import java.util.HashMap;
import java.util.Map;

/**
 * 变量名归一化工具。
 * <p>上下文规范值统一存 snake_case；读取时按「规范名 → camelCase 别名 → 历史别名」兜底，
 * 仅转换 key 写法，值不做任何改动。
 */
public final class MessageVars {

    private MessageVars() {
    }

    /** 历史别名：旧占位符名 → 规范 snake_case 名 */
    private static final Map<String, String> ALIASES = Map.of(
            "device_location", "location"
    );

    /**
     * 从变量字典取值，按别名顺序兜底；缺失返回空串。
     */
    public static String resolve(Map<String, String> vars, String name) {
        if (vars == null || name == null || name.isEmpty()) {
            return "";
        }
        String value = vars.get(name);
        if (value != null) {
            return value;
        }
        value = vars.get(camelToSnake(name));
        if (value != null) {
            return value;
        }
        String canonical = ALIASES.get(name);
        if (canonical != null) {
            value = vars.get(canonical);
        }
        return value == null ? "" : value;
    }

    /**
     * camelCase / PascalCase → snake_case；已是 snake_case 时保持不变。
     */
    public static String camelToSnake(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        StringBuilder sb = new StringBuilder(input.length() + 4);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * snake_case → camelCase；无下划线时原样返回。
     * 例：device_name → deviceName；deviceName → deviceName。
     */
    public static String snakeToCamel(String input) {
        if (input == null || !input.contains("_")) {
            return input;
        }
        StringBuilder sb = new StringBuilder(input.length());
        boolean upperNext = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '_') {
                upperNext = true;
                continue;
            }
            sb.append(upperNext ? Character.toUpperCase(c) : c);
            upperNext = false;
        }
        return sb.toString();
    }

    /**
     * 在规范 snake_case 字典基础上补一层 camelCase 只读别名。
     * <p>兼容背景：LegacyRenderer 与旧微信描述符渲染按字面 key 取值，不做 camel 兜底；
     * 业务侧只写 snake_case 时，存量模板里的 {@code {{deviceName}}} 会渲染为空串。
     * snake_case 为权威键；同名 camel 键已存在时不覆盖。
     */
    public static Map<String, Object> withCamelAliases(Map<String, String> vars) {
        Map<String, Object> out = new HashMap<>();
        if (vars != null) {
            vars.forEach(out::put);
            vars.forEach((key, value) -> {
                String camel = snakeToCamel(key);
                if (camel != null && !camel.equals(key) && !out.containsKey(camel)) {
                    out.put(camel, value);
                }
            });
        }
        return out;
    }
}
