package com.netsight.modules.alert.message.render;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;

/**
 * 通道类型渲染器：按通道类型注册，实例只换凭据；同类型内部差异下沉到模板行 render_spec_json。
 */
public interface MessageRenderer {

    /** 通道类型标识（sms / wechat / pushplus）。 */
    String channelType();

    /**
     * 渲染上下文与模板行为下发产物。
     *
     * @throws MessageRenderException 模板号/字段缺失或变量不可解析时抛出
     */
    RenderedMessage render(MessageContext ctx, NotificationTemplate template);
}
