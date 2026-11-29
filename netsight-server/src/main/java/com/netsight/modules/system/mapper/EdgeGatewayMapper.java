package com.netsight.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.netsight.modules.system.entity.EdgeGateway;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 边缘网关 Mapper
 */
@Mapper
public interface EdgeGatewayMapper extends BaseMapper<EdgeGateway> {

    /**
     * 驾驶舱网关概览：按 last_heartbeat_time 实时计算，避免 online_status 缓存过期。
     * online/offline 只统计启用网关；disabled 单独统计。
     */
    @Select("""
            SELECT
              COUNT(*) AS total,
              COALESCE(SUM(CASE WHEN status = 1 AND last_heartbeat_time >= #{threshold} THEN 1 ELSE 0 END), 0) AS online,
              COALESCE(SUM(CASE WHEN status = 1 AND (last_heartbeat_time IS NULL OR last_heartbeat_time < #{threshold}) THEN 1 ELSE 0 END), 0) AS offline,
              COALESCE(SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END), 0) AS disabled
            FROM edge_gateway
            WHERE del_flag = 0
            """)
    Map<String, Object> selectOverview(@Param("threshold") LocalDateTime threshold);
}
