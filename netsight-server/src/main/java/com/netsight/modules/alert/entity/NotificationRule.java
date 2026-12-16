package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通知路由规则（自动发送策略）。
 * <p>管理员只配置"哪些事件要通知、通知谁"；发什么内容、走哪个渠道由外部消息平台按场景决定。
 * <p>表内 template_id / channels_json 为历史列，代码不再读写（v1.7.0 清理）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("notification_rule")
public class NotificationRule extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 规则名称 */
    private String ruleName;

    /** 关联事件类型（当前仅允许 device_offline） */
    private String eventType;

    /** 接收人策略 JSON（如 {"type":"fixed","contactIds":[1,2]}） */
    private String receiverStrategyJson;

    /** 是否启用：1启用/0停用 */
    private Integer enabled;

    /**
     * 同一告警最短发送间隔（分钟）：同一 bizId + 业务类型在该窗口内只发送一次；0=不限制。
     * 缺省 1440（24 小时），设备恢复事件到达时清除计时，恢复后再离线立即重新通知。
     */
    private Integer sendIntervalMinutes;
}
