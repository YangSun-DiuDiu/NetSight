package com.netsight.modules.message.client;

import com.netsight.modules.message.config.MessagePlatformProperties;
import com.netsight.modules.message.dto.PlatformMessageRequest;
import com.netsight.modules.message.dto.PlatformSendResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 本地 mock：只在 dev/test 且显式开启 {@code netsight.message-platform.mock=true} 时生效。
 * <p>prod 由 {@code MessagePlatformGuard} 直接拒绝启动，不存在"生产静默不发"。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "netsight.message-platform.mock", havingValue = "true")
public class MockMessagePlatformClient implements MessagePlatformClient {

    private final MessagePlatformProperties properties;

    @Override
    public PlatformSendResult send(PlatformMessageRequest request, boolean fast) {
        PlatformSendResult result = new PlatformSendResult();
        result.setAccepted(true);
        result.setMock(true);
        result.setHttpStatus(200);
        result.setRequestId("mock-" + UUID.randomUUID());
        result.setMessageId("mock-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        result.setPlatformStatus("SUCCESS");
        result.setAttempts(1);
        result.setCostMs(0);
        log.info("[mock] 消息平台发送 scene={} bizId={} receiveType={} receive={} vars={}",
                request.getSceneCode(), request.getBizId(), request.getReceiveType(),
                mask(request.getReceiveValue()), request.getVariables());
        return result;
    }

    private String mask(String value) {
        if (value == null || value.length() < 7) {
            return "***";
        }
        return value.substring(0, 3) + "****" + value.substring(value.length() - 4);
    }
}
