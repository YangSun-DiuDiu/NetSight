package com.netsight.modules.alert.message.render;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;

import java.util.Map;

/**
 * 通道类型渲染器：按通道类型注册，实例只换凭据；同类型内部差异由平台注册表 / 通道配置提供。
 */
public interface MessageRenderer {

    /** 通道类型标识（sms / wechat / pushplus）。 */
    String channelType();

    /**
     * 渲染上下文与模板行为下发产物。
     *
     * @param ctx           统一消息上下文（超集变量字典）
     * @param template      模板行（文案 / 绑定 / 启停；不再承载供应商参数）
     * @param channelConfig 通道实例解密后的配置（凭据 / 签名等租户级参数），可能为 null
     * @throws MessageRenderException 模板号/字段缺失或必填变量不可解析时抛出
     */
    RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig);

    /** 兼容旧调用：无通道配置时按空配置渲染。 */
    default RenderedMessage render(MessageContext ctx, NotificationTemplate template) {
        return render(ctx, template, Map.of());
    }
}
