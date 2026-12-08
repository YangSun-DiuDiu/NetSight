package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通知路由规则（自动发送策略）
 * 管理员配置：事件类型 → 触发条件 → 接收人策略 → 绑定场景编码
 * 事件中心按 event_type 匹配规则，实现业务与通道解耦
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("notification_rule")
public class NotificationRule extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 规则名称 */
    private String ruleName;

    /** 关联事件类型 */
    private String eventType;

    /** 触发条件表达式 JSON（如 {"severity":"critical"}，空=全部匹配） */
    private String conditionJson;

    /** 接收人策略 JSON（如 {"type":"fixed","contactIds":[1,2]}） */
    private String receiverStrategyJson;

    /** 绑定的消息场景编码（message_scene.scene_code） */
    private String sceneCode;

    /** 绑定的模板渠道类型（与 notification_template.channel_type 精确匹配，如 aliyun_sms/wechat/pushplus） */
    private String channelType;

    /** 是否启用：1启用/0停用 */
    private Integer enabled;
}
