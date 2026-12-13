package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void supportedWhitelist() {
        assertTrue(BizTypeRegistry.isSupported("device_offline"));
        assertTrue(BizTypeRegistry.isSupported("order_dispatch"));
        assertTrue(BizTypeRegistry.isSupported("login_code"));
        assertTrue(BizTypeRegistry.isSupported("inspection_notice"));
        assertFalse(BizTypeRegistry.isSupported("tpl_manual"));
        assertFalse(BizTypeRegistry.isSupported(null));
    }
}
