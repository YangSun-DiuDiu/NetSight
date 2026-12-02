package com.netsight.gateway.core;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 网关运行态（内存权威状态）：云端连接、上报统计、设备状态缓存、补传队列长度。
 * 本地管理页面（状态总览）与上报调度均读取本类。
 */
@Slf4j
@Component
public class RuntimeState {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 云端连通性（由心跳成功/失败刷新） */
    private final AtomicBoolean cloudConnected = new AtomicBoolean(false);
    /** 最近心跳时间 */
    private volatile String lastHeartbeatTime = "-";
    /** 最近一次心跳回执中的云端时间 */
    private volatile String lastHeartbeatAckTime = "-";
    /** 云端时间 - 本地时间（毫秒），用于校时与排障 */
    private volatile long serverTimeOffsetMs = 0L;
    /** 最近状态快照时间 */
    private volatile String lastSnapshotTime = "-";
    /** 快照累计次数 / 失败次数 */
    private final AtomicLong snapshotCount = new AtomicLong(0);
    private final AtomicLong snapshotFailCount = new AtomicLong(0);
    /** 心跳累计次数 */
    private final AtomicLong heartbeatCount = new AtomicLong(0);
    /** 告警累计转发次数 / 失败次数 */
    private final AtomicLong alertForwardCount = new AtomicLong(0);
    private final AtomicLong alertFailCount = new AtomicLong(0);
    /** 补传队列长度（由 CacheQueue 维护） */
    private final AtomicLong cacheQueueSize = new AtomicLong(0);
    /** 最后一次错误信息 */
    private volatile String lastError = "-";

    /** 设备状态缓存：deviceCode -> DeviceState（快照聚合后写入，供管理页展示） */
    private final Map<String, DeviceState> deviceStates = new ConcurrentHashMap<>();

    /** 最近一次清单同步结果 */
    private volatile String lastSyncResult = "-";

    /** 设备清单向云端同步状态 */
    private volatile String lastInventorySyncAt = "-";
    private volatile String lastInventorySyncResult = "-";
    private volatile String nextInventoryRetryAt = "-";
    private volatile long inventorySyncFailCount = 0L;
    private volatile String inventorySyncStatus = "pending";
    private volatile long inventoryRevision = 0L;
    private volatile int inventoryDeviceCount = 0;

    public void markInventorySyncSuccess(long revision, int deviceCount) {
        lastInventorySyncAt = now();
        lastInventorySyncResult = "success";
        nextInventoryRetryAt = "-";
        inventorySyncFailCount = 0L;
        inventorySyncStatus = "success";
        inventoryRevision = revision;
        inventoryDeviceCount = deviceCount;
    }

    public void markInventorySyncFailure(String message, String nextRetryAt) {
        lastInventorySyncResult = message;
        nextInventoryRetryAt = nextRetryAt;
        inventorySyncFailCount++;
        inventorySyncStatus = "failed";
    }

    public void markInventorySyncBlocked(String message) {
        lastInventorySyncResult = message;
        nextInventoryRetryAt = "-";
        inventorySyncStatus = "empty_blocked";
    }

    public String getLastInventorySyncAt() { return lastInventorySyncAt; }
    public String getLastInventorySyncResult() { return lastInventorySyncResult; }
    public String getNextInventoryRetryAt() { return nextInventoryRetryAt; }
    public long getInventorySyncFailCount() { return inventorySyncFailCount; }
    public String getInventorySyncStatus() { return inventorySyncStatus; }
    public long getInventoryRevision() { return inventoryRevision; }
    public int getInventoryDeviceCount() { return inventoryDeviceCount; }

    @Data
    public static class DeviceState {
        private String deviceCode;
        private String deviceName;
        private String deviceIp;
        private String deviceType;
        private String location;
        private Boolean up;
        private Boolean lineAbnormal;
        private String collectedAt;
    }

    private static String now() {
        return LocalDateTime.now().format(FMT);
    }

    public void markHeartbeat() {
        heartbeatCount.incrementAndGet();
        lastHeartbeatTime = now();
    }

    public void markHeartbeatAck(String cloudTime, long offsetMs) {
        if (cloudTime != null) {
            lastHeartbeatAckTime = cloudTime;
        }
        serverTimeOffsetMs = offsetMs;
    }

    public void markSnapshot(boolean success) {
        snapshotCount.incrementAndGet();
        lastSnapshotTime = now();
        if (!success) {
            snapshotFailCount.incrementAndGet();
        }
    }

    public void markAlert(boolean success) {
        alertForwardCount.incrementAndGet();
        if (!success) {
            alertFailCount.incrementAndGet();
        }
    }

    public void markCloud(boolean connected) {
        cloudConnected.set(connected);
    }

    public void setLastError(String msg) {
        this.lastError = msg;
    }

    public void upsertDevice(DeviceState state) {
        deviceStates.put(state.getDeviceCode(), state);
    }

    /**
     * 以当前纳管清单为准修剪状态缓存：移除已不在清单内（已删除/清空）的设备残留状态。
     * <p>避免已删除设备在状态总览里被残留状态计入总数或离线数。</p>
     *
     * @param activeCodes 当前纳管设备编码集合；为空表示清单已清空，需清空全部缓存
     */
    public void pruneInactive(Collection<String> activeCodes) {
        if (activeCodes == null || activeCodes.isEmpty()) {
            deviceStates.clear();
            return;
        }
        Set<String> active = Set.copyOf(activeCodes);
        deviceStates.keySet().removeIf(code -> !active.contains(code));
    }

    public void setCacheQueueSize(long size) {
        cacheQueueSize.set(size);
    }

    public void setLastSyncResult(String result) {
        this.lastSyncResult = result;
    }

    public boolean isCloudConnected() {
        return cloudConnected.get();
    }

    public String getLastHeartbeatTime() {
        return lastHeartbeatTime;
    }

    public String getLastHeartbeatAckTime() {
        return lastHeartbeatAckTime;
    }

    public long getServerTimeOffsetMs() {
        return serverTimeOffsetMs;
    }

    public String getLastSnapshotTime() {
        return lastSnapshotTime;
    }

    public long getSnapshotCount() {
        return snapshotCount.get();
    }

    public long getSnapshotFailCount() {
        return snapshotFailCount.get();
    }

    public long getHeartbeatCount() {
        return heartbeatCount.get();
    }

    public long getAlertForwardCount() {
        return alertForwardCount.get();
    }

    public long getAlertFailCount() {
        return alertFailCount.get();
    }

    public long getCacheQueueSize() {
        return cacheQueueSize.get();
    }

    public String getLastError() {
        return lastError;
    }

    public Map<String, DeviceState> getDeviceStates() {
        return deviceStates;
    }

    public String getLastSyncResult() {
        return lastSyncResult;
    }

    public long onlineCount() {
        return deviceStates.values().stream().filter(d -> Boolean.TRUE.equals(d.getUp())).count();
    }

    public long offlineCount() {
        return deviceStates.values().stream().filter(d -> Boolean.FALSE.equals(d.getUp())).count();
    }
}
