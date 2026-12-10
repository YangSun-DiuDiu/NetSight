package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BizVariableRegistryTest {

    @Test
    void offlineVariablesContainExpectedKeys() {
        Set<String> keys = BizVariableRegistry.keys("device_offline");
        assertEquals(Set.of(
                "device_name", "device_ip", "device_type", "location",
                "time", "tenant_name", "severity_text"), keys);
    }

    @Test
    void dispatchVariablesContainExpectedKeys() {
        Set<String> keys = BizVariableRegistry.keys("order_dispatch");
        assertEquals(Set.of(
                "order_no", "repairer_name", "fault_desc", "device_name",
                "device_ip", "device_type", "location", "content",
                "tenant_name", "time"), keys);
    }

    @Test
    void loginCodeVariablesContainExpectedKeys() {
        Set<String> keys = BizVariableRegistry.keys("login_code");
        assertEquals(Set.of("code", "expire_minutes", "phone_masked"), keys);
    }

    @Test
    void unknownBizTypeHasNoVariables() {
        assertTrue(BizVariableRegistry.variables("nope").isEmpty());
    }
}
