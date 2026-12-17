package com.netsight.modules.workorder.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.common.core.R;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.entity.EdgeGateway;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.EdgeGatewayMapper;
import com.netsight.modules.system.service.DeviceQrTokenService;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.entity.WorkOrderRecord;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.mapper.WorkOrderRecordMapper;
import com.netsight.modules.workorder.service.RepairerAccountResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * H5 设备扫码核验（P0-1）：
 * 运维人员扫描设备二维码后查看设备信息，并与派给当前维修人员的待接单/维修中工单比对，
 * 核验一致后方可二次确认开工；不匹配或无法核验一律禁止开工。
 */
@Slf4j
@RestController
@RequestMapping("/m/device-scan")
@RequiredArgsConstructor
public class MobileDeviceScanController {

    private final DeviceQrTokenService deviceQrTokenService;
    private final DeviceMapper deviceMapper;
    private final EdgeGatewayMapper edgeGatewayMapper;
    private final WorkOrderMapper orderMapper;
    private final WorkOrderRecordMapper recordMapper;
    private final RepairerAccountResolver repairerAccountResolver;

    /**
     * 扫码核验：设备信息 + 当前维修人员的待接单/维修中工单及匹配结果
     */
    @GetMapping("/{token}")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> scan(@PathVariable String token) {
        Repairer repairer = currentRepairer();
        LoginUser loginUser = SecurityUtils.getLoginUser();
        Device device = resolveDevice(token, loginUser);

        List<WorkOrder> activeOrders = orderMapper.selectList(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getTenantId, loginUser.getTenantId())
                .eq(WorkOrder::getRepairerId, repairer.getId())
                .in(WorkOrder::getStatus, 1, 2)
                .orderByDesc(WorkOrder::getDispatchTime)
                .orderByDesc(WorkOrder::getId));

        List<Map<String, Object>> orderViews = new ArrayList<>();
        boolean anyMatched = false;
        boolean allUnverifiable = !activeOrders.isEmpty();
        for (WorkOrder order : activeOrders) {
            MatchInfo match = evaluate(order, device);
            if (match.matched) {
                anyMatched = true;
            }
            if (!"UNVERIFIABLE".equals(match.result)) {
                allUnverifiable = false;
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", order.getId());
            view.put("orderNo", order.getOrderNo());
            view.put("status", order.getStatus());
            view.put("statusText", order.getStatus() != null && order.getStatus() == 2 ? "维修中" : "待接单");
            view.put("faultType", order.getFaultType());
            view.put("severity", order.getSeverity());
            view.put("description", order.getDescription());
            view.put("dispatchTime", order.getDispatchTime());
            view.put("deviceName", order.getDeviceName());
            view.put("deviceIp", firstNonBlank(order.getDeviceIp(), order.getDeviceCode()));
            view.put("deviceLocation", order.getDeviceLocation());
            view.put("matchResult", match.result);
            view.put("matchLabel", match.label);
            view.put("matchBasis", match.basis);
            view.put("diffs", match.diffs);
            view.put("canStart", match.matched && order.getStatus() != null && order.getStatus() == 1);
            orderViews.add(view);
        }
        // 匹配的工单排在最前，方便运维直接看到可开工项
        orderViews.sort((a, b) -> Boolean.compare(Boolean.TRUE.equals(b.get("canStart")), Boolean.TRUE.equals(a.get("canStart"))));

        String summary;
        if (activeOrders.isEmpty()) {
            summary = "NO_ORDER";
        } else if (anyMatched) {
            summary = "MATCH";
        } else if (allUnverifiable) {
            summary = "UNVERIFIABLE";
        } else {
            summary = "MISMATCH";
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("device", buildDeviceView(device));
        data.put("orders", orderViews);
        data.put("matchSummary", summary);
        return R.ok(data);
    }

    /**
     * 二次确认开工：服务端复核工单归属、状态与设备匹配结果，一致才允许开工并写留痕
     */
    @PostMapping("/{token}/confirm-start")
    @PreAuthorize("isAuthenticated()")
    @Transactional(rollbackFor = Exception.class)
    public R<Map<String, Object>> confirmStart(@PathVariable String token, @RequestBody(required = false) Map<String, Object> body) {
        Repairer repairer = currentRepairer();
        LoginUser loginUser = SecurityUtils.getLoginUser();
        Device device = resolveDevice(token, loginUser);

        Object orderIdObj = body == null ? null : body.get("orderId");
        if (orderIdObj == null) {
            throw new ServiceException(500, "缺少工单ID");
        }
        Long orderId;
        try {
            orderId = Long.valueOf(String.valueOf(orderIdObj));
        } catch (NumberFormatException e) {
            throw new ServiceException(500, "工单ID非法");
        }

        WorkOrder order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getRepairerId(), repairer.getId())
                || !Objects.equals(order.getTenantId(), loginUser.getTenantId())) {
            throw new ServiceException(500, "工单不存在或不属于当前维修人员");
        }
        if (order.getStatus() == null || order.getStatus() != 1) {
            throw new ServiceException(500, "仅待接单状态可确认开工");
        }
        MatchInfo match = evaluate(order, device);
        if (!match.matched) {
            if ("UNVERIFIABLE".equals(match.result)) {
                throw new ServiceException(500, "工单上报设备信息不足，无法自动核验，请联系管理员");
            }
            throw new ServiceException(500, "现场设备与工单上报设备不一致，禁止开工");
        }

        order.setStatus(2);
        order.setRepairStartTime(LocalDateTime.now());
        orderMapper.updateById(order);

        WorkOrderRecord record = new WorkOrderRecord();
        record.setTenantId(order.getTenantId());
        record.setOrderId(order.getId());
        record.setAction("scan_verify_start");
        record.setOperator(repairer.getName());
        record.setContent("扫码核验设备一致，确认开工（现场设备：" + nullToDash(device.getDeviceName())
                + " / " + nullToDash(device.getIpAddress()) + "）");
        recordMapper.insert(record);

        log.info("扫码核验开工 orderId={} orderNo={} repairer={} deviceId={}",
                order.getId(), order.getOrderNo(), repairer.getName(), device.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", order.getId());
        data.put("orderNo", order.getOrderNo());
        data.put("status", order.getStatus());
        return R.ok("核验一致，已开始维修", data);
    }

    private Repairer currentRepairer() {
        return repairerAccountResolver.resolve(SecurityUtils.getLoginUser());
    }

    /**
     * 令牌解析设备并校验同租户；对无效令牌与跨租户统一返回同一提示，避免探测设备是否存在
     */
    private Device resolveDevice(String token, LoginUser loginUser) {
        Long deviceId = deviceQrTokenService.parseDeviceId(token);
        if (deviceId == null) {
            throw new ServiceException(500, "二维码无效或已失效");
        }
        Device device = deviceMapper.selectById(deviceId);
        if (device == null || device.getTenantId() == null
                || !device.getTenantId().equals(loginUser.getTenantId())) {
            throw new ServiceException(500, "设备不存在或无权访问");
        }
        return device;
    }

    private Map<String, Object> buildDeviceView(Device device) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", device.getId());
        d.put("deviceCode", device.getDeviceCode());
        d.put("deviceName", device.getDeviceName());
        d.put("deviceType", device.getDeviceType());
        d.put("deviceTypeText", deviceTypeText(device.getDeviceType()));
        d.put("brand", device.getBrand());
        d.put("model", device.getModel());
        d.put("ipAddress", device.getIpAddress());
        d.put("location", device.getLocation());
        d.put("status", device.getStatus());
        d.put("lineStatus", device.getLineStatus());
        d.put("statusText", deviceStatusText(device));
        d.put("warrantyExpire", device.getWarrantyExpire());
        d.put("warrantyStatus", warrantyStatus(device.getWarrantyExpire()));
        if (device.getGatewayId() != null) {
            EdgeGateway gw = edgeGatewayMapper.selectById(device.getGatewayId());
            d.put("gatewayName", gw == null ? null : gw.getGatewayName());
        }
        return d;
    }

    /**
     * 设备与工单上报设备匹配判定：
     *  1) 工单有 deviceId：以设备 ID 为准（一致/不一致）；
     *  2) 无 deviceId（当前告警自动建单未写 deviceId）：按 IP、设备编码比对，任一一致视为一致；
     *     注意告警建单把 IP 存进 deviceCode，此时 deviceCode 与 deviceIp 相同，按 IP 口径处理；
     *  3) 工单缺少可比对标识：无法自动核验（UNVERIFIABLE），不放行。
     */
    MatchInfo evaluate(WorkOrder order, Device device) {
        MatchInfo info = new MatchInfo();
        if (order.getDeviceId() != null) {
            info.basis = "设备ID";
            if (order.getDeviceId().equals(device.getId())) {
                info.result = "MATCH";
                info.label = "一致";
                info.matched = true;
            } else {
                info.result = "MISMATCH";
                info.label = "不一致";
            }
        } else {
            String orderIp = norm(order.getDeviceIp());
            String orderCode = norm(order.getDeviceCode());
            String deviceIp = norm(device.getIpAddress());
            String deviceCode = norm(device.getDeviceCode());
            boolean compared = false;
            boolean matchedAny = false;
            String basis = null;

            if (!orderIp.isEmpty() && !deviceIp.isEmpty()) {
                compared = true;
                if (orderIp.equals(deviceIp)) {
                    matchedAny = true;
                    basis = "IP地址";
                }
            }
            if (!orderCode.isEmpty()) {
                if (!orderCode.equals(orderIp)) {
                    // 真实设备编码比对
                    if (!deviceCode.isEmpty()) {
                        compared = true;
                        if (orderCode.equals(deviceCode)) {
                            matchedAny = true;
                            basis = "设备编码";
                        }
                    }
                } else if (orderIp.isEmpty() && !deviceIp.isEmpty()) {
                    // 无 deviceIp、deviceCode 存的是 IP 的兜底
                    compared = true;
                    if (orderCode.equals(deviceIp)) {
                        matchedAny = true;
                        basis = "IP地址";
                    }
                }
            }
            if (matchedAny) {
                info.result = "MATCH";
                info.label = "一致";
                info.basis = basis;
                info.matched = true;
            } else if (compared) {
                info.result = "MISMATCH";
                info.label = "不一致";
                info.basis = "IP地址/设备编码";
            } else {
                info.result = "UNVERIFIABLE";
                info.label = "无法自动核验";
                info.basis = "";
            }
        }
        info.diffs = buildDiffs(order, device);
        return info;
    }

    private List<Map<String, Object>> buildDiffs(WorkOrder order, Device device) {
        List<Map<String, Object>> diffs = new ArrayList<>();
        addDiff(diffs, "deviceName", "设备名称", order.getDeviceName(), device.getDeviceName(), false);
        addDiff(diffs, "deviceIp", "管理IP", firstNonBlank(order.getDeviceIp(), order.getDeviceCode()),
                device.getIpAddress(), true);
        addDiff(diffs, "deviceLocation", "部署位置", order.getDeviceLocation(), device.getLocation(), false);
        return diffs;
    }

    private void addDiff(List<Map<String, Object>> diffs, String field, String label,
                         String orderValue, String deviceValue, boolean decisive) {
        if (!StringUtils.hasText(orderValue) || !StringUtils.hasText(deviceValue)) {
            return;
        }
        if (norm(orderValue).equals(norm(deviceValue))) {
            return;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("field", field);
        d.put("label", label);
        d.put("orderValue", orderValue);
        d.put("deviceValue", deviceValue);
        d.put("decisive", decisive);
        diffs.add(d);
    }

    private String deviceStatusText(Device device) {
        if (device.getStatus() == null || device.getStatus() == 0) {
            return "离线";
        }
        if (device.getLineStatus() != null && device.getLineStatus() == 1) {
            return "链路异常";
        }
        return "在线";
    }

    private String deviceTypeText(String type) {
        if (type == null) {
            return "-";
        }
        switch (type) {
            case "network":
                return "网络设备";
            case "camera":
                return "视频摄像头";
            case "nvr":
                return "NVR录像机";
            case "door_controller":
                return "门禁控制器";
            default:
                return type;
        }
    }

    private String warrantyStatus(LocalDate expire) {
        if (expire == null) {
            return "none";
        }
        return expire.isBefore(LocalDate.now()) ? "expired" : "in_warranty";
    }

    private String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : b;
    }

    private String nullToDash(String s) {
        return StringUtils.hasText(s) ? s : "-";
    }

    static class MatchInfo {
        String result;
        String label;
        String basis;
        boolean matched;
        List<Map<String, Object>> diffs = new ArrayList<>();
    }
}