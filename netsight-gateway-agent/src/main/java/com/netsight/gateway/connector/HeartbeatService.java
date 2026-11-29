package com.netsight.gateway.connector;

import com.netsight.gateway.core.ConfigHolder;
import com.netsight.gateway.core.RuntimeState;
import com.netsight.gateway.sync.LocalInventoryDocument;
import com.netsight.gateway.sync.LocalInventoryStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 心跳上报：每 30s POST /edge/report/heartbeat，
 * 云端以 last_heartbeat_time 为唯一事实源，90s 无心跳判离线。
 */
@Slf4j
@Component
public class HeartbeatService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ConfigHolder configHolder;
    private final CloudClient cloudClient;
    private final RuntimeState runtimeState;
    private final LocalInventoryStore inventoryStore;

    public HeartbeatService(ConfigHolder configHolder, CloudClient cloudClient,
                            RuntimeState runtimeState, LocalInventoryStore inventoryStore) {
        this.configHolder = configHolder;
        this.cloudClient = cloudClient;
        this.runtimeState = runtimeState;
        this.inventoryStore = inventoryStore;
    }

    @Scheduled(fixedDelay = 30000)
    public void heartbeat() {
        ConfigHolder.GatewayConfig cfg = configHolder.getConfig();
        if (cfg == null) {
            return;
        }
        LocalInventoryDocument doc = inventoryStore.read();
        String body = "{\"gatewayCode\":\"" + cfg.getGatewayCode() + "\","
                + "\"status\":\"online\","
                + "\"inventoryRevision\":" + doc.getRevision() + ","
                + "\"inventoryDeviceCount\":" + doc.getDevices().size() + ","
                + "\"lastInventorySyncAt\":\"" + runtimeState.getLastInventorySyncAt() + "\","
                + "\"inventorySyncStatus\":\"" + runtimeState.getInventorySyncStatus() + "\","
                + "\"time\":\"" + LocalDateTime.now().format(FMT) + "\"}";
        boolean ok = false;
        CloudClient.HeartbeatAck ack = cloudClient.sendHeartbeat(body);
        ok = ack != null && ack.online();
        if (ok) {
            runtimeState.markHeartbeat();
            runtimeState.markCloud(true, runtimeState.getCurrentLink());
            runtimeState.setLastError("-");
            if (ack.serverTime() != null) {
                try {
                    long offsetMs = OffsetDateTime.parse(ack.serverTime()).toInstant().toEpochMilli()
                            - ack.receivedAtMillis();
                    runtimeState.markHeartbeatAck(ack.serverTime(), offsetMs);
                } catch (Exception e) {
                    log.debug("云端回执时间解析失败: {}", ack.serverTime());
                }
            }
        } else {
            runtimeState.markCloud(false, runtimeState.getCurrentLink());
            runtimeState.setLastError("云端不可达（心跳失败）");
        }
        log.debug("心跳上报: {} -> {}", ok ? "成功" : "失败", cfg.getCloud().getBaseUrl());
    }
}
