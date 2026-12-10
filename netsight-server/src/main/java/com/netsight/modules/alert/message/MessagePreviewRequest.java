package com.netsight.modules.alert.message;

import lombok.Data;

import java.util.Map;

/**
 * 模板预览请求体（/alert/template/preview）。
 */
@Data
public class MessagePreviewRequest {

    /** 业务类型编码（device_offline/order_dispatch/login_code） */
    private String bizType;

    /** 通道类型（族类型或实例类型均可，注册中心按族归一化） */
    private String channelType;

    /** 绑定的通道实例 ID（可为空，按类型默认模板匹配） */
    private Long channelId;

    /** 预览变量字典（snake_case） */
    private Map<String, Object> vars;
}
