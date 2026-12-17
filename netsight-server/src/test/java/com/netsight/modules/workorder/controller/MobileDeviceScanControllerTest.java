package com.netsight.modules.workorder.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.netsight.common.core.R;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.EdgeGatewayMapper;
import com.netsight.modules.system.service.DeviceQrTokenService;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.entity.WorkOrderRecord;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.mapper.WorkOrderRecordMapper;
import com.netsight.modules.workorder.service.RepairerAccountResolver;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MobileDeviceScanControllerTest {

    @Mock private DeviceQrTokenService tokenService;
    @Mock private DeviceMapper deviceMapper;
    @Mock private EdgeGatewayMapper edgeGatewayMapper;
    @Mock private WorkOrderMapper orderMapper;
    @Mock private WorkOrderRecordMapper recordMapper;
    @Mock private RepairerAccountResolver repairerAccountResolver;

    private MobileDeviceScanController controller;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, WorkOrder.class);
        controller = new MobileDeviceScanController(tokenService, deviceMapper, edgeGatewayMapper,
                orderMapper, recordMapper, repairerAccountResolver);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(90L);
        loginUser.setTenantId(34L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
        Repairer repairer = new Repairer();
        repairer.setId(27L);
        repairer.setName("维修员甲");
        repairer.setTenantId(34L);
        lenient().when(repairerAccountResolver.resolve(any())).thenReturn(repairer);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Device device(long id, long tenantId) {
        Device d = new Device();
        d.setId(id);
        d.setTenantId(tenantId);
        d.setDeviceName("核心交换机");
        d.setDeviceCode("DEV001");
        d.setDeviceType("network");
        d.setIpAddress("192.168.1.10");
        d.setLocation("机房A");
        d.setStatus(0);
        return d;
    }

    private WorkOrder order(long id, long tenantId, Long deviceId, String deviceIp, String deviceCode, int status) {
        WorkOrder o = new WorkOrder();
        o.setId(id);
        o.setTenantId(tenantId);
        o.setOrderNo("34-WO2612180001");
        o.setDeviceId(deviceId);
        o.setDeviceName("核心交换机");
        o.setDeviceIp(deviceIp);
        o.setDeviceCode(deviceCode);
        o.setDeviceLocation("机房A");
        o.setStatus(status);
        o.setRepairerId(27L);
        return o;
    }

    // ===== 匹配规则 =====

    @Test
    void matchByDeviceId() {
        MobileDeviceScanController.MatchInfo info = controller.evaluate(order(1L, 34L, 5L, null, null, 1), device(5L, 34L));
        assertTrue(info.matched);
        assertEquals("MATCH", info.result);
        assertEquals("设备ID", info.basis);
    }

    @Test
    void mismatchByDeviceId() {
        MobileDeviceScanController.MatchInfo info = controller.evaluate(order(1L, 34L, 6L, null, null, 1), device(5L, 34L));
        assertFalse(info.matched);
        assertEquals("MISMATCH", info.result);
    }

    @Test
    void alertOrderWithoutDeviceIdMatchesByIp() {
        // 告警自动建单：deviceId 为空、deviceCode 存的是 IP
        WorkOrder o = order(1L, 34L, null, "192.168.1.10", "192.168.1.10", 1);
        MobileDeviceScanController.MatchInfo info = controller.evaluate(o, device(5L, 34L));
        assertTrue(info.matched);
        assertEquals("MATCH", info.result);
        assertEquals("IP地址", info.basis);
    }

    @Test
    void alertOrderWithoutDeviceIdMismatchByIp() {
        WorkOrder o = order(1L, 34L, null, "192.168.1.99", "192.168.1.99", 1);
        MobileDeviceScanController.MatchInfo info = controller.evaluate(o, device(5L, 34L));
        assertFalse(info.matched);
        assertEquals("MISMATCH", info.result);
        assertTrue(info.diffs.stream().anyMatch(d -> "deviceIp".equals(d.get("field"))));
    }

    @Test
    void matchByDeviceCodeWhenNoDeviceIdAndNoMatchingIp() {
        WorkOrder o = order(1L, 34L, null, "10.0.0.1", "DEV001", 1);
        MobileDeviceScanController.MatchInfo info = controller.evaluate(o, device(5L, 34L));
        assertTrue(info.matched);
        assertEquals("MATCH", info.result);
        assertEquals("设备编码", info.basis);
    }

    @Test
    void unverifiableWhenOrderHasNoIdentifiers() {
        WorkOrder o = order(1L, 34L, null, null, null, 1);
        MobileDeviceScanController.MatchInfo info = controller.evaluate(o, device(5L, 34L));
        assertFalse(info.matched);
        assertEquals("UNVERIFIABLE", info.result);
    }

    // ===== 扫码接口 =====

    @Test
    void scanReturnsDeviceAndMatchedOrder() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 34L));
        WorkOrder o = order(472L, 34L, null, "192.168.1.10", "192.168.1.10", 1);
        when(orderMapper.selectList(any())).thenReturn(List.of(o));

        R<Map<String, Object>> res = controller.scan("v1.5.sig");
        assertEquals(200, res.getCode());
        Map<String, Object> data = res.getData();
        assertEquals("MATCH", data.get("matchSummary"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orders = (List<Map<String, Object>>) data.get("orders");
        assertEquals(1, orders.size());
        assertEquals(472L, orders.get(0).get("id"));
        assertEquals(Boolean.TRUE, orders.get(0).get("canStart"));
        @SuppressWarnings("unchecked")
        Map<String, Object> dev = (Map<String, Object>) data.get("device");
        assertEquals("核心交换机", dev.get("deviceName"));
        assertEquals("离线", dev.get("statusText"));
    }

    @Test
    void scanRejectsInvalidToken() {
        when(tokenService.parseDeviceId("bad")).thenReturn(null);
        ServiceException ex = assertThrows(ServiceException.class, () -> controller.scan("bad"));
        assertTrue(ex.getMessage().contains("二维码无效"));
    }

    @Test
    void scanRejectsCrossTenantDevice() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 99L));
        ServiceException ex = assertThrows(ServiceException.class, () -> controller.scan("v1.5.sig"));
        assertTrue(ex.getMessage().contains("无权访问"));
    }

    // ===== 确认开工 =====

    @Test
    void confirmStartBlocksMismatchAndDoesNotUpdateOrder() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 34L));
        WorkOrder o = order(472L, 34L, null, "192.168.1.99", "192.168.1.99", 1);
        when(orderMapper.selectById(472L)).thenReturn(o);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> controller.confirmStart("v1.5.sig", Map.of("orderId", 472L)));
        assertTrue(ex.getMessage().contains("不一致"));
        verify(orderMapper, never()).updateById(any(WorkOrder.class));
        verify(recordMapper, never()).insert(any(WorkOrderRecord.class));
    }

    @Test
    void confirmStartRejectsUnverifiable() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 34L));
        WorkOrder o = order(472L, 34L, null, null, null, 1);
        when(orderMapper.selectById(472L)).thenReturn(o);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> controller.confirmStart("v1.5.sig", Map.of("orderId", 472L)));
        assertTrue(ex.getMessage().contains("无法自动核验"));
        verify(orderMapper, never()).updateById(any(WorkOrder.class));
    }

    @Test
    void confirmStartRejectsOtherRepairerOrder() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 34L));
        WorkOrder o = order(472L, 34L, 5L, null, null, 1);
        o.setRepairerId(999L);
        when(orderMapper.selectById(472L)).thenReturn(o);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> controller.confirmStart("v1.5.sig", Map.of("orderId", 472L)));
        assertTrue(ex.getMessage().contains("不属于当前维修人员"));
    }

    @Test
    void confirmStartSucceedsWhenMatched() {
        when(tokenService.parseDeviceId("v1.5.sig")).thenReturn(5L);
        when(deviceMapper.selectById(5L)).thenReturn(device(5L, 34L));
        WorkOrder o = order(472L, 34L, 5L, null, null, 1);
        when(orderMapper.selectById(472L)).thenReturn(o);

        R<Map<String, Object>> res = controller.confirmStart("v1.5.sig", Map.of("orderId", 472L));
        assertEquals(200, res.getCode());
        assertEquals(2, o.getStatus());
        assertNotNull(o.getRepairStartTime());
        verify(orderMapper).updateById(o);
        ArgumentCaptor<WorkOrderRecord> captor = ArgumentCaptor.forClass(WorkOrderRecord.class);
        verify(recordMapper).insert(captor.capture());
        assertEquals("scan_verify_start", captor.getValue().getAction());
        assertTrue(captor.getValue().getContent().contains("扫码核验设备一致"));
    }
}