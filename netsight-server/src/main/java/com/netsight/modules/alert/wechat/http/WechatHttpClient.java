package com.netsight.modules.alert.wechat.http;

import java.util.Map;

/**
 * 微信接口 HTTP 客户端抽象，便于单元测试注入 mock。
 * <p>仅服务于网页授权（换 openid），不承担模板消息推送。
 */
public interface WechatHttpClient {

    String get(String url, Map<String, Object> params, int timeoutMs);

    String postJson(String url, String body, int timeoutMs);
}
