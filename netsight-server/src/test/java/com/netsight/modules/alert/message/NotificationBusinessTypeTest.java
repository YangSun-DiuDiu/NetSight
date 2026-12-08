package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class NotificationBusinessTypeTest {

    @Test
    void configurableContainsSevenPushableTypesAndExcludesGatewayAndManual() {
        List<NotificationBusinessType> all = NotificationBusinessType.configurable();
        List<String> codes = all.stream().map(NotificationBusinessType::getCode).toList();
        assertEquals(7, codes.size());
        assertTrue(codes.contains("device_offline"));
        assertTrue(codes.contains("device_line_abnormal"));
        assertTrue(codes.contains("device_recovered"));
        assertTrue(codes.contains("device_cpu_high"));
        assertTrue(codes.contains("device_mem_high"));
        assertTrue(codes.contains("stock_low"));
        assertTrue(codes.contains("order_dispatch"));
        assertFalse(codes.contains("gateway_offline"));
        assertFalse(codes.contains("gateway_recovered"));
        assertFalse(codes.contains("manual_notify"));
    }

    @Test
    void sceneOfMapsEventTypeToSceneCode() {
        assertEquals("tpl_device_offline", NotificationBusinessType.sceneOf("device_offline"));
        assertEquals("tpl_order_dispatch", NotificationBusinessType.sceneOf("order_dispatch"));
        assertNull(NotificationBusinessType.sceneOf("gateway_offline"));
        assertNull(NotificationBusinessType.sceneOf("not_exist"));
    }

    @Test
    void fromCodeReturnsEmptyForUnknown() {
        assertTrue(NotificationBusinessType.fromCode("xxx").isEmpty());
        assertEquals("设备离线", NotificationBusinessType.fromCode("device_offline").orElseThrow().getName());
    }
}
