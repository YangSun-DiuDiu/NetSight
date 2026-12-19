package com.netsight.modules.workorder.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.SysTenantMapper;
import com.netsight.modules.workorder.entity.WorkOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 移动端工单展示补全（租户名、设备兜底信息、故障/级别/设备类型中文文案）。
 * 由维修工单（/m/order）与移动派单（/m/dispatch）共用，保证两端口径一致。
 */
@Service
@RequiredArgsConstructor
public class MobileWorkOrderViewService {

    private final SysTenantMapper tenantMapper;
    private final DeviceMapper deviceMapper;

    public void enrichOrders(List<WorkOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        Set<Long> tenantIds = orders.stream().map(WorkOrder::getTenantId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, SysTenant> tenantMap = tenantIds.isEmpty() ? Collections.emptyMap()
                : tenantMapper.selectBatchIds(tenantIds).stream()
                .collect(Collectors.toMap(SysTenant::getId, t -> t, (a, b) -> a));
        Set<Long> deviceIds = orders.stream().map(WorkOrder::getDeviceId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Device> deviceMap = deviceIds.isEmpty() ? Collections.emptyMap()
                : deviceMapper.selectBatchIds(deviceIds).stream()
                .collect(Collectors.toMap(Device::getId, d -> d, (a, b) -> a));
        for (WorkOrder order : orders) {
            SysTenant tenant = tenantMap.get(order.getTenantId());
            if (tenant != null) {
                order.setTenantName(tenant.getTenantName());
            }
            Device device = order.getDeviceId() == null ? null : deviceMap.get(order.getDeviceId());
            if (device == null && order.getTenantId() != null) {
                device = findFallbackDevice(order);
            }
            if (device != null) {
                String snapshotCode = order.getDeviceCode();
                boolean codeMissing = !StringUtils.hasText(snapshotCode);
                // 事件自动建单历史把设备 IP 写入 device_code，匹配到真实设备后改用设备编码展示，避免与 IP 重复
                boolean codeIsIp = StringUtils.hasText(snapshotCode)
                        && (snapshotCode.equals(order.getDeviceIp()) || snapshotCode.equals(device.getIpAddress()));
                if ((codeMissing || codeIsIp) && StringUtils.hasText(device.getDeviceCode())) {
                    order.setDeviceCode(device.getDeviceCode());
                }
                if (!StringUtils.hasText(order.getDeviceName())) {
                    order.setDeviceName(device.getDeviceName());
                }
                if (!StringUtils.hasText(order.getDeviceIp())) {
                    order.setDeviceIp(device.getIpAddress());
                }
                if (!StringUtils.hasText(order.getDeviceType())) {
                    order.setDeviceType(device.getDeviceType());
                }
                if (!StringUtils.hasText(order.getDeviceLocation())) {
                    order.setDeviceLocation(device.getLocation());
                }
                order.setBrand(device.getBrand());
                order.setModel(device.getModel());
                order.setDeviceStatus(device.getStatus());
                order.setDeviceLineStatus(device.getLineStatus());
            }
            order.setSourceText(sourceText(order.getSourceType()));
            order.setFaultTypeText(faultTypeText(order.getFaultType()));
            order.setSeverityText(severityText(order.getSeverity()));
            order.setDeviceTypeText(deviceTypeText(order.getDeviceType()));
        }
    }

    /** 老工单无 deviceId 时，按同租户设备编码 / 名称唯一匹配补全设备信息；不唯一则不猜。 */
    private Device findFallbackDevice(WorkOrder order) {
        if (StringUtils.hasText(order.getDeviceCode())) {
            List<Device> byCode = deviceMapper.selectList(new LambdaQueryWrapper<Device>()
                    .eq(Device::getTenantId, order.getTenantId())
                    .eq(Device::getDeviceCode, order.getDeviceCode())
                    .last("LIMIT 2"));
            if (byCode.size() == 1) {
                return byCode.get(0);
            }
        }
        if (StringUtils.hasText(order.getDeviceName())) {
            List<Device> byName = deviceMapper.selectList(new LambdaQueryWrapper<Device>()
                    .eq(Device::getTenantId, order.getTenantId())
                    .eq(Device::getDeviceName, order.getDeviceName())
                    .last("LIMIT 2"));
            if (byName.size() == 1) {
                return byName.get(0);
            }
        }
        return null;
    }

    private String sourceText(String type) {
        if (type == null) return "";
        switch (type) {
            case "event": return "告警事件";
            case "manual": return "手动建单";
            case "inspection": return "点检异常";
            default: return type;
        }
    }

    private String faultTypeText(String type) {
        if (type == null) return "";
        switch (type) {
            case "offline": return "设备离线";
            case "line_abnormal": return "链路异常";
            case "manual": return "手动建单";
            case "inspection": return "点检异常";
            default: return type;
        }
    }

    private String severityText(String severity) {
        if (severity == null) return "";
        switch (severity) {
            case "critical": return "高危";
            case "warning": return "一般";
            case "info": return "信息";
            default: return severity;
        }
    }

    private String deviceTypeText(String type) {
        if (type == null) return "";
        switch (type) {
            case "network": return "网络设备";
            case "camera": return "摄像头";
            case "nvr": return "NVR 录像机";
            case "door_controller": return "门禁控制器";
            default: return type;
        }
    }
}