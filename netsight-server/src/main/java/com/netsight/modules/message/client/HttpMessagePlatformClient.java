package com.netsight.modules.message.client;

import com.netsight.modules.message.config.MessagePlatformProperties;
import com.netsight.modules.message.dto.PlatformMessageRequest;
import com.netsight.modules.message.dto.PlatformSendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 外部消息平台 HTTP 客户端。
 * <p>平台无鉴权（单租户 + IP 白名单），只带 {@code X-Request-Id} 便于对账。
 * <p>重试语义：
 * <ul>
 *   <li>429 / 5xx / 超时 / 连接失败 → 可重试，复用同一 bizId（平台幂等）；</li>
 *   <li>400 / 401 / 403 / 404 → 不可重试；</li>
 *   <li>{@code code="0"} 但 status=FAILED_RETRYABLE → 已受理，平台后台重试，<b>调用方不得重发</b>。</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "netsight.message-platform.mock", havingValue = "false", matchIfMissing = true)
public class HttpMessagePlatformClient implements MessagePlatformClient {

    private static final int MAX_RAW_LENGTH = 4000;

    private final MessagePlatformProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpMessagePlatformClient(MessagePlatformProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(200, properties.getConnectTimeoutMs())))
                .build();
    }

    @Override
    public PlatformSendResult send(PlatformMessageRequest request, boolean fast) {
        long start = System.currentTimeMillis();
        int maxAttempts = fast ? 1 : Math.max(1, properties.getMaxAttempts());
        PlatformSendResult last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (attempt > 1) {
                sleep(intervalMs(attempt - 2));
            }
            last = doSend(request, fast);
            last.setAttempts(attempt);
            if (last.isAccepted() || !last.isRetryable()) {
                break;
            }
            log.warn("消息平台调用失败，准备重试 scene={} bizId={} attempt={}/{} code={} msg={}",
                    request.getSceneCode(), request.getBizId(), attempt, maxAttempts,
                    last.getErrorCode(), last.getErrorMsg());
        }
        if (last == null) {
            last = PlatformSendResult.localFailure("MP_CONNECT_FAILED", "未发起请求", 0);
        }
        last.setCostMs(System.currentTimeMillis() - start);
        return last;
    }

    private PlatformSendResult doSend(PlatformMessageRequest request, boolean fast) {
        if (!properties.isEnabled()) {
            return PlatformSendResult.localFailure("MP_DISABLED", "消息平台总开关已关闭", 0);
        }
        if (!StringUtils.hasText(properties.getBaseUrl())) {
            return PlatformSendResult.localFailure("MP_NOT_CONFIGURED", "未配置 netsight.message-platform.base-url", 0);
        }

        String requestId = UUID.randomUUID().toString();
        String body;
        try {
            body = objectMapper.writeValueAsString(payload(request));
        } catch (Exception e) {
            return PlatformSendResult.localFailure("MP_INVALID_REQUEST", "报文序列化失败: " + e.getMessage(), 0);
        }

        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url()))
                .timeout(Duration.ofMillis(readTimeout(fast)))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Request-Id", requestId)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            PlatformSendResult result = parse(response.statusCode(), response.body());
            result.setRequestId(requestId);
            return result;
        } catch (HttpTimeoutException e) {
            PlatformSendResult r = PlatformSendResult.localFailure("MP_TIMEOUT",
                    "消息平台读超时(" + readTimeout(fast) + "ms)", 0);
            r.setRetryable(true);
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return PlatformSendResult.localFailure("MP_CONNECT_FAILED", "请求被中断", 0);
        } catch (Exception e) {
            PlatformSendResult r = PlatformSendResult.localFailure("MP_CONNECT_FAILED",
                    "连接消息平台失败: " + e.getMessage(), 0);
            r.setRetryable(true);
            return r;
        }
    }

    private Map<String, Object> payload(PlatformMessageRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sceneCode", request.getSceneCode());
        body.put("bizId", request.getBizId());
        if (StringUtils.hasText(request.getTenantId())) {
            body.put("tenantId", request.getTenantId());
        }
        body.put("receiveType", request.getReceiveType());
        body.put("receiveValue", request.getReceiveValue());
        if (request.getVariables() != null && !request.getVariables().isEmpty()) {
            body.put("variables", request.getVariables());
        }
        if (request.isForceSend()) {
            body.put("forceSend", true);
        }
        if (StringUtils.hasText(request.getCallbackUrl())) {
            body.put("callbackUrl", request.getCallbackUrl());
        }
        return body;
    }

    private PlatformSendResult parse(int httpStatus, String rawBody) {
        PlatformSendResult result = new PlatformSendResult();
        result.setHttpStatus(httpStatus);
        result.setRawResponse(truncate(rawBody));

        Map<String, Object> root = null;
        if (StringUtils.hasText(rawBody)) {
            try {
                root = objectMapper.readValue(rawBody, new TypeReference<Map<String, Object>>() {
                });
            } catch (Exception ignored) {
                // 非 JSON（网关错误页等），按 HTTP 状态归类
            }
        }

        if (httpStatus == 429) {
            String code = text(root, "code");
            result.setErrorCode(StringUtils.hasText(code) ? code : "MP_RATE_LIMITED");
            result.setErrorMsg(StringUtils.hasText(text(root, "message")) ? text(root, "message") : "平台限流");
            result.setRetryable(true);
            return result;
        }
        if (httpStatus >= 500) {
            result.setErrorCode(textOr(root, "code", "MP_SERVER_ERROR"));
            result.setErrorMsg(textOr(root, "message", "消息平台服务端错误 HTTP " + httpStatus));
            result.setRetryable(true);
            return result;
        }
        if (root == null) {
            result.setErrorCode("MP_BAD_RESPONSE");
            result.setErrorMsg("消息平台返回非 JSON 响应 HTTP " + httpStatus);
            return result;
        }

        String code = text(root, "code");
        if (!"0".equals(code)) {
            result.setErrorCode(StringUtils.hasText(code) ? code : "MP_BAD_RESPONSE");
            result.setErrorMsg(textOr(root, "message", "消息平台返回失败"));
            result.setRetryable(httpStatus == 429);
            return result;
        }

        result.setAccepted(true);
        Object dataObj = root.get("data");
        Map<String, Object> data = dataObj instanceof Map<?, ?> m ? cast(m) : Map.of();
        result.setMessageId(text(data, "messageId"));
        result.setThirdPartyMsgId(text(data, "thirdPartyMsgId"));
        result.setDuplicated(Boolean.parseBoolean(textOr(data, "duplicated", "false")));
        result.setPlatformStatus(result.isDuplicated()
                ? "DUPLICATE" : textOr(data, "status", "SUCCESS"));
        result.setErrorCode(text(data, "errorCode"));
        result.setErrorMsg(text(data, "errorMsg"));
        result.setMock(Boolean.parseBoolean(textOr(data, "mock", "false")));
        // 幂等命中同样代表平台已受理（可能不回带 messageId），不能当失败处理
        if (!StringUtils.hasText(result.getMessageId()) && !result.isDuplicated()) {
            result.setAccepted(false);
            result.setErrorCode("MP_BAD_RESPONSE");
            result.setErrorMsg("平台返回 code=0 但缺少 messageId");
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private String url() {
        String base = properties.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String path = StringUtils.hasText(properties.getSendPath()) ? properties.getSendPath().trim() : "/api/v1/messages";
        return path.startsWith("/") ? base + path : base + "/" + path;
    }

    private int readTimeout(boolean fast) {
        return fast ? properties.getLoginReadTimeoutMs() : properties.getReadTimeoutMs();
    }

    private int intervalMs(int index) {
        try {
            List<String> parts = List.of(properties.getRetryIntervals().split(","));
            int i = Math.min(index, parts.size() - 1);
            return Math.max(0, Integer.parseInt(parts.get(i).trim()));
        } catch (Exception e) {
            return 1000;
        }
    }

    private void sleep(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String text(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    private String textOr(Map<String, Object> map, String key, String def) {
        String v = text(map, key);
        return StringUtils.hasText(v) ? v : def;
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= MAX_RAW_LENGTH ? s : s.substring(0, MAX_RAW_LENGTH);
    }
}
