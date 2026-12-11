package com.netsight.modules.alert.message;

import lombok.Getter;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 统一消息上下文：业务动作 → 业务类型 + 规范变量字典，与通道、模板解耦。
 * <p>变量统一存 snake_case；{@link #getVar(String)} 内部按 camelCase / 历史别名兜底读取。
 */
@Getter
public class MessageContext {

    /** 业务类型编码 */
    private final String bizType;

    /** 租户ID */
    private final Long tenantId;

    /** 业务ID（去重/追溯） */
    private final String bizId;

    /** 事件中心事件ID快照（仅事件驱动链路有值，登录验证码/人工派单等为 null） */
    private final Long eventId;

    /** 原始事件类型快照（事件表 event_type 原值，如 gateway_offline；bizType 为归一化后的业务类型） */
    private final String eventType;

    /** 命中的通知规则ID快照（仅事件驱动且命中规则时有值） */
    private final Long ruleId;

    /** 命中的通知规则名称快照 */
    private final String ruleName;

    /** 标题（渲染前业务侧给出的标题，可被模板标题覆盖） */
    private final String title;

    /** 事件级别 */
    private final String severity;

    /** 跳转地址 */
    private final String jumpUrl;

    /** 发生时间 */
    private final LocalDateTime occurredAt;

    /** 规范变量字典（snake_case） */
    private final Map<String, String> vars;

    private MessageContext(Builder b) {
        this.bizType = b.bizType;
        this.tenantId = b.tenantId;
        this.bizId = b.bizId;
        this.eventId = b.eventId;
        this.eventType = b.eventType;
        this.ruleId = b.ruleId;
        this.ruleName = b.ruleName;
        this.title = b.title == null ? "" : b.title;
        this.severity = b.severity == null ? "" : b.severity;
        this.jumpUrl = b.jumpUrl == null ? "" : b.jumpUrl;
        this.occurredAt = b.occurredAt == null ? LocalDateTime.now() : b.occurredAt;
        this.vars = Map.copyOf(b.vars);
    }

    public static Builder builder(String bizType, Long tenantId, String bizId) {
        return new Builder(bizType, tenantId, bizId);
    }

    /** 按规范名/别名取值；缺失返回空串。 */
    public String getVar(String name) {
        return MessageVars.resolve(vars, name);
    }

    /** 不可变变量字典副本。 */
    public Map<String, String> vars() {
        return vars;
    }

    public static final class Builder {

        private final String bizType;
        private final Long tenantId;
        private final String bizId;
        private Long eventId;
        private String eventType;
        private Long ruleId;
        private String ruleName;
        private String title = "";
        private String severity = "";
        private String jumpUrl = "";
        private LocalDateTime occurredAt;
        private final Map<String, String> vars = new HashMap<>();

        private Builder(String bizType, Long tenantId, String bizId) {
            this.bizType = bizType;
            this.tenantId = tenantId;
            this.bizId = bizId;
        }

        /** 事件中心事件ID快照（事件驱动链路）。 */
        public Builder eventId(Long eventId) {
            this.eventId = eventId;
            return this;
        }

        /** 原始事件类型快照（事件表 event_type 原值）。 */
        public Builder eventType(String eventType) {
            this.eventType = eventType;
            return this;
        }

        /** 命中规则ID快照。 */
        public Builder ruleId(Long ruleId) {
            this.ruleId = ruleId;
            return this;
        }

        /** 命中规则名称快照。 */
        public Builder ruleName(String ruleName) {
            this.ruleName = ruleName;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder severity(String severity) {
            this.severity = severity;
            return this;
        }

        public Builder jumpUrl(String jumpUrl) {
            this.jumpUrl = jumpUrl;
            return this;
        }

        public Builder occurredAt(LocalDateTime occurredAt) {
            this.occurredAt = occurredAt;
            return this;
        }

        /** 写入规范变量；null 归一化为空串。 */
        public Builder put(String key, String value) {
            this.vars.put(key, value == null ? "" : value);
            return this;
        }

        public Builder putAll(Map<String, String> values) {
            if (values != null) {
                values.forEach(this::put);
            }
            return this;
        }

        public MessageContext build() {
            return new MessageContext(this);
        }
    }
}
