package com.netsight.modules.message.dto;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 平台发送请求体（POST /api/v1/messages）。
 */
@Data
@Builder
public class PlatformMessageRequest {

    private String sceneCode;
    private String bizId;
    private String tenantId;
    private String receiveType;
    private String receiveValue;
    private Map<String, Object> variables;
    private boolean forceSend;
    private String callbackUrl;
}
