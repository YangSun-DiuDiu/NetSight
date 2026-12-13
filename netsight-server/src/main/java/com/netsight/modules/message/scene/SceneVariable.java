package com.netsight.modules.message.scene;

import lombok.Data;

/**
 * 场景变量契约（与平台模板 variablesJson 一一对应）。
 * <p>{@code source} 是 NetSight {@code MessageContext} 里的变量名；平台侧变量名由 {@code name} 决定。
 */
@Data
public class SceneVariable {

    /** 平台模板变量名（camelCase），必须与模板 ${} 完全一致。 */
    private String name;

    /** STRING / INT / DECIMAL / BOOL。 */
    private String type = "STRING";

    /** 平台模板是否必填。 */
    private boolean required;

    /** MessageContext 变量名（snake_case）。 */
    private String source;

    /** 取值为空时的兜底值（用于平台必填但业务可能缺失的字段）。 */
    private String defaultValue;

    /** 字符串最大长度，超出截断；<=0 表示默认 200。 */
    private int maxLength = 200;
}
