package com.netsight.modules.system.service;

import com.netsight.common.exception.ServiceException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeviceQrTokenServiceTest {

    private final DeviceQrTokenService service = new DeviceQrTokenService("test-device-qr-secret", "jwt-secret");

    @Test
    void tokenRoundTrip() {
        String token = service.createToken(123L);
        assertTrue(token.startsWith("v1.123."));
        assertEquals(123L, service.parseDeviceId(token));
    }

    @Test
    void tokenIsStaticAndStable() {
        assertEquals(service.createToken(7L), service.createToken(7L));
        assertEquals(service.createToken(7L), new DeviceQrTokenService("test-device-qr-secret", "other").createToken(7L));
    }

    @Test
    void tamperedTokenRejected() {
        String token = service.createToken(123L);
        String[] parts = token.split("\\.");
        // 篡改设备ID
        assertNull(service.parseDeviceId("v1." + (123 + 1) + "." + parts[2]));
        // 篡改签名
        String sig = parts[2];
        char first = sig.charAt(0);
        char swapped = first == 'A' ? 'B' : 'A';
        assertNull(service.parseDeviceId("v1.123." + swapped + sig.substring(1)));
        // 格式非法
        assertNull(service.parseDeviceId(""));
        assertNull(service.parseDeviceId("v2.123." + parts[2]));
        assertNull(service.parseDeviceId("v1.abc." + parts[2]));
        assertNull(service.parseDeviceId("v1.123.not-base64!!"));
    }

    @Test
    void differentSecretRejected() {
        String token = service.createToken(5L);
        DeviceQrTokenService other = new DeviceQrTokenService("another-secret", "jwt-secret");
        assertNull(other.parseDeviceId(token));
    }

    @Test
    void fallsBackToJwtSecretWhenDeviceSecretBlank() {
        DeviceQrTokenService fallback = new DeviceQrTokenService("", "jwt-secret");
        String token = fallback.createToken(9L);
        assertEquals(9L, fallback.parseDeviceId(token));
        assertEquals(9L, new DeviceQrTokenService(" ", "jwt-secret").parseDeviceId(token));
        // 与独立密钥生成的不同
        assertNull(fallback.parseDeviceId(service.createToken(9L)));
    }

    @Test
    void missingSecretRejectedOnCreateAndParse() {
        DeviceQrTokenService empty = new DeviceQrTokenService("", "");
        assertThrows(ServiceException.class, () -> empty.createToken(1L));
        assertNull(empty.parseDeviceId("v1.1.abc"));
    }
}