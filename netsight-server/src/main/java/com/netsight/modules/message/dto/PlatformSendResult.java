package com.netsight.modules.message.dto;

import lombok.Data;

/**
 * 平台发送结果（已按平台语义归一）。
 * <p>注意：{@code accepted=true} 只表示平台已受理（可能仍在后台重试），不代表用户已收到。
 */
@Data
public class PlatformSendResult {

    /** 平台是否受理（code == "0" 且拿到 messageId）。 */
    private boolean accepted;

    private int httpStatus;

    private String requestId;

    private String messageId;

    /**
     * 渠道侧消息ID（平台返回的 {@code data.thirdPartyMsgId}，如阿里云短信的 {@code 211019497137605579^0}）。
     * 用于到渠道控制台对账；平台在 MOCK 或未落地渠道时可能为空，此处回退为平台 messageId。
     */
    private String thirdPartyMsgId;

    /** SUCCESS / ACCEPTED / FAILED_RETRYABLE / DUPLICATE。 */
    private String platformStatus;

    private boolean duplicated;

    /** 平台错误码（400004 等）或本地错误码（MP_TIMEOUT 等）。 */
    private String errorCode;

    private String errorMsg;

    private long costMs;

    /** 实际尝试次数（含首次）。 */
    private int attempts;

    /** 失败后是否值得重试（由客户端在尝试耗尽后给出）。 */
    private boolean retryable;

    private boolean mock;

    /** 平台原始响应（截断后用于日志）。 */
    private String rawResponse;

    public static PlatformSendResult localFailure(String code, String msg, int attempts) {
        PlatformSendResult r = new PlatformSendResult();
        r.setAccepted(false);
        r.setErrorCode(code);
        r.setErrorMsg(msg);
        r.setAttempts(attempts);
        return r;
    }
}
