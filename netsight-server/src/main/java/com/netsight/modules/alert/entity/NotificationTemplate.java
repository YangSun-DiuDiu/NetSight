package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通知消息模板
 * 各通道（sms/wechat）内容模板，支持 {{var}} 占位符由事件变量渲染
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("notification_template")
public class NotificationTemplate extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 模板编码（租户内唯一，如 tpl_device_offline） */
    private String templateCode;

    /** 模板名称 */
    private String templateName;

    /** 适用通道类型：sms / wechat / pushplus（类型兜底；channelId 为空时按此匹配默认模板） */
    private String channelType;

    /** 绑定的具体通道实例ID（notify_channel.id；方案B：模板直接绑定已配好参数的通道实例；为空=该类型默认模板） */
    private Long channelId;

    /** 模板内容（{{device_name}} 占位符） */
    private String content;

    /** 标题模板（PushPlus 标题 / 日志摘要） */
    private String titleTemplate;

    /** 通道私有渲染参数 JSON（短信模板号+paramMap、微信 fields+templateId 等） */
    private String renderSpecJson;

    /** 模板变量定义 JSON（短信权威）：[{source,provider,varType,required,example,description,sort}] */
    private String variablesJson;

    /** 接收人策略 JSON：fixed 联系人组 / tenant_broadcast 租户群发 / dynamic 调用方传入 */
    private String receiverStrategyJson;

    /** 渲染版本：1=旧逻辑（Legacy），2=统一模型 */
    private Integer specVersion;

    /** 1=参数缺失待运营配置，禁止发送 */
    private Integer needsConfig;

    /** 是否启用 */
    private Integer enabled;
}
