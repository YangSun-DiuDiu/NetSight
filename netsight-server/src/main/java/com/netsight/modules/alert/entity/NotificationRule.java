package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通知路由规则（自动发送策略）
 * 管理员配置：事件类型（仅 device_offline）→ 接收人策略 → 绑定一个消息模板（1:1）。
 * 渠道由模板行 channel_id 决定，规则不直接选渠道。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("notification_rule")
public class NotificationRule extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 规则名称 */
    private String ruleName;

    /** 关联事件类型（v6 仅允许 device_offline） */
    private String eventType;

    /** 绑定的消息模板ID（notification_template.id，1:1，必填） */
    private Long templateId;

    /** 接收人策略 JSON（如 {"type":"fixed","contactIds":[1,2]}） */
    private String receiverStrategyJson;

    /** 是否启用：1启用/0停用 */
    private Integer enabled;
}
