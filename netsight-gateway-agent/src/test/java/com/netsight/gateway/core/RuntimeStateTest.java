package com.netsight.gateway.core;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeStateTest {

    private static RuntimeState.DeviceState state(String code, Boolean up) {
        RuntimeState.DeviceState st = new RuntimeState.DeviceState();
        st.setDeviceCode(code);
        st.setUp(up);
        return st;
    }

    @Test
    void pruneInactiveRemovesDevicesNotInActiveList() {
        RuntimeState state = new RuntimeState();
        state.upsertDevice(state("DEV-A", Boolean.TRUE));
        state.upsertDevice(state("DEV-B", Boolean.FALSE));

        // 清单只剩 DEV-A，DEV-B 已被删除，其残留状态必须被清理
        state.pruneInactive(Set.of("DEV-A"));

        assertFalse(state.getDeviceStates().containsKey("DEV-B"));
        assertTrue(state.getDeviceStates().containsKey("DEV-A"));
        assertEquals(1, state.getDeviceStates().size());
        assertEquals(1, state.onlineCount());
        assertEquals(0, state.offlineCount());
    }

    @Test
    void pruneInactiveClearsAllWhenActiveListEmpty() {
        RuntimeState state = new RuntimeState();
        state.upsertDevice(state("DEV-A", Boolean.TRUE));
        state.upsertDevice(state("DEV-B", Boolean.FALSE));

        state.pruneInactive(Set.of());

        assertTrue(state.getDeviceStates().isEmpty());
        assertEquals(0, state.onlineCount());
        assertEquals(0, state.offlineCount());
    }
}
