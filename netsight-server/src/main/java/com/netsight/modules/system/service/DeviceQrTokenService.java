package com.netsight.modules.system.service;

import com.netsight.common.exception.ServiceException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 设备二维码扫码令牌：v1.&lt;deviceId&gt;.&lt;sig&gt;
 * <p>
 * 二维码里只放令牌，不放 IP/设备名称/位置等明文信息；令牌用 HMAC-SHA256 签名，
 * 签名不可伪造、不可通过改数字遍历其他设备；令牌为静态令牌，重新部署后已打印标签仍有效。
 * 签名密钥优先取 netsight.device-qr.secret，未配置时回退 jwt.secret。
 */
@Service
public class DeviceQrTokenService {

    private static final String VERSION = "v1";
    private static final String HMAC_ALG = "HmacSHA256";
    /** 取 HMAC 前 16 字节（128 bit）做签名，Base64URL 无填充后 22 个字符，控制二维码密度 */
    private static final int SIG_BYTES = 16;

    private final byte[] secretBytes;

    public DeviceQrTokenService(@Value("${netsight.device-qr.secret:}") String configuredSecret,
                                @Value("${jwt.secret:}") String jwtSecret) {
        String secret = StringUtils.hasText(configuredSecret) ? configuredSecret : jwtSecret;
        this.secretBytes = StringUtils.hasText(secret) ? secret.getBytes(StandardCharsets.UTF_8) : new byte[0];
    }

    /**
     * 生成设备扫码令牌。
     */
    public String createToken(Long deviceId) {
        if (deviceId == null) {
            throw new ServiceException(500, "设备ID不能为空");
        }
        if (secretBytes.length == 0) {
            throw new ServiceException(500, "设备二维码签名密钥未配置");
        }
        String payload = VERSION + "." + deviceId;
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(payload));
        return payload + "." + sig;
    }

    /**
     * 解析并校验令牌，返回设备ID；格式非法、版本不符或签名错误统一返回 null。
     */
    public Long parseDeviceId(String token) {
        if (!StringUtils.hasText(token) || secretBytes.length == 0) {
            return null;
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3 || !VERSION.equals(parts[0])) {
            return null;
        }
        long deviceId;
        try {
            deviceId = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (deviceId <= 0) {
            return null;
        }
        byte[] provided;
        try {
            provided = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return null;
        }
        byte[] expected = hmac(VERSION + "." + deviceId);
        if (provided.length != expected.length || !MessageDigest.isEqual(provided, expected)) {
            return null;
        }
        return deviceId;
    }

    private byte[] hmac(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            byte[] full = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            byte[] sig = new byte[SIG_BYTES];
            System.arraycopy(full, 0, sig, 0, SIG_BYTES);
            return sig;
        } catch (Exception e) {
            throw new IllegalStateException("设备二维码令牌签名失败", e);
        }
    }
}