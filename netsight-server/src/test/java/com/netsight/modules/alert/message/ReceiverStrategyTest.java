package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReceiverStrategyTest {

    @Test
    void parsesFixedContactIdsFromNumbersAndStrings() {
        String json = "{\"type\":\"fixed\",\"contactIds\":[12,15,\"18\"],\"mergeMode\":\"override\"}";
        assertEquals(List.of(12L, 15L, 18L), ReceiverStrategy.fixedContactIds(json));
        assertEquals("fixed", ReceiverStrategy.type(json));
        assertEquals("override", ReceiverStrategy.mergeMode(json));
    }

    @Test
    void mergeModeDefaultsOverrideAndAcceptsMerge() {
        assertEquals("override", ReceiverStrategy.mergeMode("{\"type\":\"fixed\",\"contactIds\":[1]}"));
        assertEquals("merge", ReceiverStrategy.mergeMode("{\"mergeMode\":\"merge\"}"));
    }

    @Test
    void malformedJsonReturnsEmptyInsteadOfThrowing() {
        assertEquals(List.of(), ReceiverStrategy.fixedContactIds("{bad json"));
        assertNull(ReceiverStrategy.type(null));
        assertFalse(ReceiverStrategy.isValidType("weird"));
        assertTrue(ReceiverStrategy.isValidType("tenant_broadcast"));
    }
}
