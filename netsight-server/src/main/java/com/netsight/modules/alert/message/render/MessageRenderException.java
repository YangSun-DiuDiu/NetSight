package com.netsight.modules.alert.message.render;

/**
 * 模板渲染失败：模板号/字段缺失、变量不可解析等。
 */
public class MessageRenderException extends RuntimeException {

    public MessageRenderException(String message) {
        super(message);
    }

    public MessageRenderException(String message, Throwable cause) {
        super(message, cause);
    }
}
