package com.netsight.modules.alert.message;

import com.netsight.modules.alert.message.BizVariableRegistry.VariableDef;
import org.junit.jupiter.api.Test;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class BizVariableRegistryTest {

    @Test
    void offlineVariablesContainRequiredKeys() {
        Set<String> keys = BizVariableRegistry.keys("device_offline");
        assertEquals(Set.of(
                "device_name", "device_ip", "device_type", "location",
                "time", "tenant_name", "severity_text"), keys);

        Set<String> required = BizVariableRegistry.variables("device_offline").stream()
                .filter(VariableDef::required)
                .map(VariableDef::key)
                .collect(Collectors.toSet());
        assertEquals(Set.of("device_name", "device_ip", "time"), required);
    }

    @Test
    void dispatchVariablesContainOrderKeys() {
        Set<String> keys = BizVariableRegistry.keys("order_dispatch");
        assertEquals(Set.of(
                "order_no", "repairer_name", "fault_desc", "device_name",
                "device_ip", "device_type", "location", "content",
                "tenant_name", "time"), keys);

        Set<String> required = BizVariableRegistry.variables("order_dispatch").stream()
                .filter(VariableDef::required)
                .map(VariableDef::key)
                .collect(Collectors.toSet());
        assertEquals(Set.of("order_no", "repairer_name", "time"), required);
    }

    @Test
    void loginCodeVariablesContainCode() {
        Set<String> keys = BizVariableRegistry.keys("login_code");
        assertEquals(Set.of("code", "expire_minutes", "phone_masked"), keys);

        Set<String> required = BizVariableRegistry.variables("login_code").stream()
                .filter(VariableDef::required)
                .map(VariableDef::key)
                .collect(Collectors.toSet());
        assertEquals(Set.of("code", "expire_minutes"), required);
    }

    @Test
    void unknownBizTypeHasNoVariables() {
        assertTrue(BizVariableRegistry.variables("nope").isEmpty());
    }
}
