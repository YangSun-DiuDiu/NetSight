package com.netsight.modules.alert.wechat;

import lombok.Data;

/**
 * 微信授权配置保存请求：appSecret 留空表示不修改。
 */
@Data
public class WechatOAuthConfigRequest {

    private String appId;

    private String appSecret;

    private String publicBaseUrl;
}
