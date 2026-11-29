-- NetSight v1.3.3：边缘网关在线判定改为按 last_heartbeat_time 实时计算
-- 说明：online_status 仅作缓存；列表/驾驶舱/筛选统一按 last_heartbeat_time 判断。
-- 执行前请确认 idx_edge_gateway_last_heartbeat 不存在（MySQL 8 不支持 ADD INDEX IF NOT EXISTS）。

ALTER TABLE edge_gateway
  ADD INDEX idx_edge_gateway_last_heartbeat (last_heartbeat_time);

-- 初始化历史缓存：把超过 90 秒无心跳但仍为 1 的网关先置 0，避免上线瞬间大屏虚高
UPDATE edge_gateway
SET online_status = 0
WHERE online_status = 1
  AND (last_heartbeat_time IS NULL OR last_heartbeat_time < NOW() - INTERVAL 90 SECOND);
