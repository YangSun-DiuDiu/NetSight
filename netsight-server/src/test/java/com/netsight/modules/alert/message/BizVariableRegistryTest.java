package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BizVariableRegistryTest {

    @Test
    void offlineVariablesContainRequiredKeys() {
        Set<String> keys = BizVariableRegistry.keys("device_offline");
        assertTrue(keys.containsAll(Set.of(
                "device_name", "device_ip", "device_type", "location",
                "time", "tenant_name", "severity_text")));
    }

    @Test
    void dispatchVariablesContainOrderKeys() {
        Set<String> keys = BizVariableRegistry.keys("order_dispatch");
        assertTrue(keys.containsAll(Set.of(
                "order_no", "repairer_name", "fault_desc", "device_name",
                "device_ip", "device_type", "location", "content",
                "tenant_name", "time")));
    }

    @Test
    void loginCodeVariablesContainCode() {
        Set<String> keys = BizVariableRegistry.keys("login_code");
        assertTrue(keys.containsAll(Set.of("code", "expire_minutes", "phone_masked")));
    }

    @Test
    void unknownBizTypeHasNoVariables() {
        assertTrue(BizVariableRegistry.variables("nope").isEmpty());
    }
}
