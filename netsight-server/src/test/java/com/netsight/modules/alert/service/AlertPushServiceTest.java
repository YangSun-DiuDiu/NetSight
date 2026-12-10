package com.netsight.modules.alert.service;

import com.netsight.modules.alert.entity.EventRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;

/**
 * AlertManager 告警名 → 事件类型映射测试。
 * 断言落在入库 EventRecord.getEventType()，覆盖外线异常三条映射（工单自动建单联动依赖）、
 * resolved 优先、未知 alertname 原样透传与标准格式缺省值。
 */
@ExtendWith(MockitoExtension.class)
class AlertPushServiceTest {

    @Mock
    private EventCenterService eventCenterService;

    private AlertPushService service;

    @BeforeEach
    void setUp() {
        service = new AlertPushService(eventCenterService, JsonMapper.builder().build());
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "网络设备离线故障, device_offline",
            "设备离线, device_offline",
            "设备外线状态异常, device_line_abnormal",
            "外线异常, device_line_abnormal",
            "外线链路异常, device_line_abnormal",
            "故障恢复, device_recovered",
            "告警恢复, device_recovered"
    })
    void alertnameMapsToExpectedEventType(String alertname, String expected) {
        assertEquals(expected, pushAlert(alertname, "firing"));
    }

    @Test
    void resolvedStatusTakesPrecedenceOverLineAbnormalMapping() {
        assertEquals("device_recovered", pushAlert("外线异常", "resolved"));
    }

    @Test
    void resolvedStatusTakesPrecedenceOverOfflineMapping() {
        assertEquals("device_recovered", pushAlert("设备离线", "resolved"));
    }

    @Test
    void unknownAlertnamePassesThroughUnchanged() {
        // 非 v6 保留映射的未知 alertname 原样入库，由 EventCenter 守卫只入库不发送
        assertEquals("自定义未知告警X", pushAlert("自定义未知告警X", "firing"));
    }

    @Test
    void standardBodyWithoutEventTypeFallsBackToUnknownEvent() {
        Map<String, Object> body = new HashMap<>();
        body.put("event_type", null);
        body.put("status", "firing");

        service.push(body, 1L);

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(eventCenterService).receiveEvent(captor.capture());
        assertEquals("unknown_event", captor.getValue().getEventType());
    }

    @Test
    void standardBodyKeepsDeclaredEventType() {
        Map<String, Object> body = new HashMap<>();
        body.put("event_type", "device_offline");
        body.put("biz_id", "BIZ-1");

        service.push(body, 1L);

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(eventCenterService).receiveEvent(captor.capture());
        assertEquals("device_offline", captor.getValue().getEventType());
        assertEquals("BIZ-1", captor.getValue().getBizId());
    }

    // ---------- 辅助 ----------

    /** 构造单条 AlertManager v4 alert 报文，返回入库事件的 event_type。 */
    private String pushAlert(String alertname, String status) {
        Map<String, Object> labels = new HashMap<>();
        labels.put("alertname", alertname);
        Map<String, Object> alert = new HashMap<>();
        alert.put("status", status);
        alert.put("labels", labels);
        Map<String, Object> body = new HashMap<>();
        body.put("alerts", List.of(alert));

        List<Long> ids = service.push(body, 1L);
        assertEquals(1, ids.size(), "单条 alert 应产生 1 个事件");

        ArgumentCaptor<EventRecord> captor = ArgumentCaptor.forClass(EventRecord.class);
        verify(eventCenterService).receiveEvent(captor.capture());
        EventRecord event = captor.getValue();
        assertEquals(Long.valueOf(1L), event.getTenantId());
        return event.getEventType();
    }
}
