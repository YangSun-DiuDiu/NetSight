package com.netsight.modules.message.scene;

import com.netsight.modules.alert.message.MessageContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 变量投影：按场景契约从 {@link MessageContext} 取值、转类型、截断。
 * <p>平台模板 {@code strictVariables=true}，多传变量会被 400006 拒绝，因此这里
 * 只输出目录里声明过的字段，绝不透传整个上下文。
 */
@Slf4j
@Component
public class SceneVariables {

    private static final int DEFAULT_MAX_LENGTH = 200;

    public Map<String, Object> project(MessageContext ctx, SceneDefinition scene) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (SceneVariable v : scene.getVariables()) {
            String raw = ctx.getVar(v.getSource());
            if (!StringUtils.hasText(raw)) {
                raw = v.getDefaultValue();
            }
            if (!StringUtils.hasText(raw)) {
                if (v.isRequired()) {
                    throw new LocalSceneException("LOCAL_VAR_MISSING",
                            "场景[" + scene.getCode() + "]缺少必填变量[" + v.getName() + "]");
                }
                continue;
            }
            out.put(v.getName(), convert(scene.getCode(), v, raw.trim()));
        }
        return out;
    }

    private Object convert(String sceneCode, SceneVariable v, String value) {
        try {
            return switch (v.getType()) {
                case "INT" -> Integer.valueOf(value);
                case "DECIMAL" -> new BigDecimal(value);
                case "BOOL" -> Boolean.valueOf(value);
                default -> truncate(value, v.getMaxLength());
            };
        } catch (NumberFormatException e) {
            throw new LocalSceneException("LOCAL_VAR_INVALID",
                    "场景[" + sceneCode + "]变量[" + v.getName() + "]不是合法的 " + v.getType() + ": " + value);
        }
    }

    private String truncate(String value, int maxLength) {
        int limit = maxLength > 0 ? maxLength : DEFAULT_MAX_LENGTH;
        return value.length() <= limit ? value : value.substring(0, limit);
    }
}
