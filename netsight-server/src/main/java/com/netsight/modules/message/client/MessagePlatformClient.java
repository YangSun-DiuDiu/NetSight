package com.netsight.modules.message.client;

import com.netsight.modules.message.dto.PlatformMessageRequest;
import com.netsight.modules.message.dto.PlatformSendResult;

/**
 * 全项目唯一的外部消息平台出口。
 */
public interface MessagePlatformClient {

    /**
     * @param request 平台报文
     * @param fast    true=登录验证码等前台链路（只试 1 次、短读超时）
     */
    PlatformSendResult send(PlatformMessageRequest request, boolean fast);
}
