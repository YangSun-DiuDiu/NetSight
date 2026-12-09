package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BizTypeRegistryTest {

    @Test
    void offlineEventsNormalizeToDeviceOffline() {
        assertEquals("device_offline", BizTypeRegistry.bizTypeOf("device_offline"));
        assertEquals("device_offline", BizTypeRegistry.bizTypeOf("gateway_offline"));
    }

    @Test
    void unsupportedEventsReturnNull() {
        assertNull(BizTypeRegistry.bizTypeOf("device_recovered"));
        assertNull(BizTypeRegistry.bizTypeOf("user_operation"));
        assertNull(BizTypeRegistry.bizTypeOf("stock_low"));
        assertNull(BizTypeRegistry.bizTypeOf("unknown_alert"));
        assertNull(BizTypeRegistry.bizTypeOf(null));
    }

    @Test
    void supportedWhitelistAndFamilies() {
        assertTrue(BizTypeRegistry.isSupported("device_offline"));
        assertTrue(BizTypeRegistry.isSupported("order_dispatch"));
        assertTrue(BizTypeRegistry.isSupported("login_code"));
        assertFalse(BizTypeRegistry.isSupported("tpl_manual"));
        assertEquals(List.of("sms", "wechat", "pushplus"),
                BizTypeRegistry.allowedFamilies("device_offline"));
        assertEquals(List.of("sms", "wechat", "pushplus"),
                BizTypeRegistry.allowedFamilies("order_dispatch"));
        assertEquals(List.of("sms"), BizTypeRegistry.allowedFamilies("login_code"));
        assertTrue(BizTypeRegistry.allowedFamilies("not_exist").isEmpty());
        assertTrue(BizTypeRegistry.allowedFamilies(null).isEmpty());
    }

    @Test
    void loginCodeIsSystemBuiltinOnly() {
        assertTrue(BizTypeRegistry.isSystemBuiltin("login_code"));
        assertFalse(BizTypeRegistry.isSystemBuiltin("device_offline"));
        assertFalse(BizTypeRegistry.isSystemBuiltin("order_dispatch"));
    }
}
