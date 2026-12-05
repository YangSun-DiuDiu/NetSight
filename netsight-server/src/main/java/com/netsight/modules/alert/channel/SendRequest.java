package com.netsight.modules.alert.channel;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 统一发送请求对象（通道中心 → 通道适配器）
 * 所有通道共用，新增通道不得修改本模型
 */
@Data
@Builder
public class SendRequest {

    /** 接收人列表（手机号 / OpenID / 邮箱地址） */
    private List<String> receiverList;

    /** 模板变量 Map（渲染用） */
    private Map<String, Object> contentVars;

    /** 已渲染好的通知内容（通道中心渲染后传入，适配器直接发送） */
    private String content;

    /** 渠道实例 ID（日志审计与去重 key 使用，可为空） */
    private Long channelId;

    /** 关联业务 ID（去重和追溯） */
    private String bizId;

    /** 所属租户ID（PushPlus 等按租户取密钥的通道使用；通道中心从事件租户透传） */
    private Long tenantId;

    /** 来源网关编码（PushPlus 等支持网关级密钥的通道使用；通道中心从事件 labels 解析，可为空） */
    private String gatewayCode;

    /** 扩展字段（如公众号跳转 URL、邮件附件） */
    private Map<String, Object> extra;

    /**
     * 渠道实例配置（本次发送的 notify_channel.config_json 解析结果）。
     * Sender 从这里读 API Key/Secret/Webhook 地址等参数，不再硬编码。
     * 由通道中心 dispatch 时按渠道实例 ID 查询后注入。
     */
    private Map<String, Object> channelConfig;

    /**
     * 渲染产物原样透传（统一模型 payload）：通道适配器按 payload 结构决定是否走统一模型路径。
     * 为空或携带 {@code legacy=true} 标记时，Sender 回落既有旧逻辑（描述符渲染/变量名推导/标题前缀等）。
     * 由 {@code MessageDispatchService} 组装请求时从 {@code RenderedMessage.getPayload()} 注入。
     */
    private Map<String, Object> payload;
}
