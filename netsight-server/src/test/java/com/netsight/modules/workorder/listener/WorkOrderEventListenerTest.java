package com.netsight.modules.workorder.listener;

import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.event.AlertEvent;
import com.netsight.modules.workorder.service.WorkOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 工单事件监听器路由回归测试（纯 Mockito，不起 Spring 容器）。
 *
 * <p>钉死 {@link WorkOrderEventListener} 的事件路由：
 * <ul>
 *   <li>device_offline / device_line_abnormal → 自动建单（I-1 修复后外线映射保留给工单域的回归保护）；</li>
 *   <li>device_recovered → 自动归档；</li>
 *   <li>未知类型（含已删通知映射的 device_cpu_high / stock_low）→ 不联动工单；</li>
 *   <li>event=null → 安全返回，不抛异常、无交互。</li>
 * </ul>
 * 通知侧是否发送不在本测试范围（由 EventCenterService 守卫测试覆盖）。
 */
@ExtendWith(MockitoExtension.class)
class WorkOrderEventListenerTest {

    @Mock
    private WorkOrderService workOrderService;

    private WorkOrderEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new WorkOrderEventListener(workOrderService);
    }

    @Test
    void deviceOfflineRoutesToAutoCreate() {
        EventRecord record = event("device_offline");

        listener.onAlertEvent(new AlertEvent(record));

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(workOrderService, times(1)).autoCreateFromEvent(captor.capture());
        assertEquals("device_offline", captor.getValue().getEventType());
        verify(workOrderService, never()).handleRecover(any());
    }

    @Test
    void deviceLineAbnormalRoutesToAutoCreate() {
        // I-1 回归钉死：外线异常 alertname→device_line_abnormal 映射按 R31 保留给工单自动建单联动，
        // 通知侧 BizTypeRegistry 仍返回 null、只入库不发送（通知口径不变）。
        EventRecord record = event("device_line_abnormal");

        listener.onAlertEvent(new AlertEvent(record));

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(workOrderService, times(1)).autoCreateFromEvent(captor.capture());
        assertEquals("device_line_abnormal", captor.getValue().getEventType());
        verify(workOrderService, never()).handleRecover(any());
    }

    @Test
    void deviceRecoveredRoutesToHandleRecover() {
        EventRecord record = event("device_recovered");

        listener.onAlertEvent(new AlertEvent(record));

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(workOrderService, times(1)).handleRecover(captor.capture());
        assertEquals("device_recovered", captor.getValue().getEventType());
        verify(workOrderService, never()).autoCreateFromEvent(any());
    }

    @Test
    void unknownEventTypeTriggersNeitherWorkOrderAction() {
        listener.onAlertEvent(new AlertEvent(event("device_cpu_high")));
        listener.onAlertEvent(new AlertEvent(event("stock_low")));
        listener.onAlertEvent(new AlertEvent(event("custom_unknown_alert")));

        verify(workOrderService, never()).autoCreateFromEvent(any());
        verify(workOrderService, never()).handleRecover(any());
    }

    @Test
    void nullEventDoesNotThrowAndHasNoInteraction() {
        assertDoesNotThrow(() -> listener.onAlertEvent(new AlertEvent(null)));

        verifyNoInteractions(workOrderService);
    }

    private static EventRecord event(String eventType) {
        EventRecord record = new EventRecord();
        record.setEventType(eventType);
        return record;
    }
}
