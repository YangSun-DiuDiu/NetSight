package com.netsight.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.service.EventCenterService;
import com.netsight.modules.system.entity.EdgeGateway;
import com.netsight.modules.system.mapper.EdgeGatewayMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 网关离线扫描：每 30 秒把超过 90 秒无心跳的启用网关置为离线，并产生离线事件。
 * <p>
 * 在线状态的权威事实源是 lastHeartbeatTime；online_status 仅作为缓存，
 * 列表/大屏查询仍按 lastHeartbeatTime 实时计算，避免缓存过期导致口径不一致。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GatewayOnlineMonitor {

    /** 90 秒无心跳判离线（心跳 30 秒，连续丢 3 次） */
    private static final long OFFLINE_THRESHOLD_SECONDS = 90L;

    private final EdgeGatewayMapper edgeGatewayMapper;
    private final EventCenterService eventCenterService;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 30_000L)
    public void scanOfflineGateways() {
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(OFFLINE_THRESHOLD_SECONDS);
        List<EdgeGateway> candidates = edgeGatewayMapper.selectList(
                new LambdaQueryWrapper<EdgeGateway>()
                        .eq(EdgeGateway::getStatus, 1)
                        .eq(EdgeGateway::getOnlineStatus, 1)
                        .and(w -> w.isNull(EdgeGateway::getLastHeartbeatTime)
                                .or()
                                .lt(EdgeGateway::getLastHeartbeatTime, threshold)));
        int changedCount = 0;
        for (EdgeGateway gateway : candidates) {
            // 条件更新保证多实例部署时只有一个实例能把 1 改成 0
            int changed = edgeGatewayMapper.update(null,
                    new LambdaUpdateWrapper<EdgeGateway>()
                            .eq(EdgeGateway::getId, gateway.getId())
                            .eq(EdgeGateway::getOnlineStatus, 1)
                            .and(w -> w.isNull(EdgeGateway::getLastHeartbeatTime)
                                    .or()
                                    .lt(EdgeGateway::getLastHeartbeatTime, threshold))
                            .set(EdgeGateway::getOnlineStatus, 0));
            if (changed == 1) {
                changedCount++;
                sendOfflineEvent(gateway);
            }
        }
        if (changedCount > 0) {
            log.info("网关离线扫描：候选 {} 台，置离线 {} 台", candidates.size(), changedCount);
        }
    }

    private void sendOfflineEvent(EdgeGateway gateway) {
        try {
            EventRecord event = new EventRecord();
            event.setTenantId(gateway.getTenantId());
            event.setEventType("gateway_offline");
            event.setEventSource("system");
            event.setSeverity("critical");
            event.setBizId("gateway:" + gateway.getGatewayCode() + ":offline");
            event.setDeviceName(gateway.getGatewayName());
            event.setDeviceIp(gateway.getIpAddress());
            event.setDeviceType("gateway");
            event.setLocation(gateway.getLocation());
            event.setContent("边缘网关离线：" + gateway.getGatewayName()
                    + "（" + gateway.getGatewayCode() + "），最后心跳 "
                    + (gateway.getLastHeartbeatTime() == null ? "无" : gateway.getLastHeartbeatTime()));
            eventCenterService.receiveEvent(event);
        } catch (Exception e) {
            log.warn("网关离线事件写入失败: {} {}", gateway.getGatewayCode(), e.getMessage());
        }
    }
}
