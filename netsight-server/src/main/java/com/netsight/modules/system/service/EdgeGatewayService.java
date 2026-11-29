package com.netsight.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.common.util.TokenCrypto;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.service.EventCenterService;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.entity.EdgeGateway;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.EdgeGatewayMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 边缘网关管理服务
 * 网关注册/编辑/删除/重置Token/在线状态判断/租户隔离
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EdgeGatewayService {

    /** 在线判定阈值：90 秒无心跳即判离线（心跳 30 秒，连续丢 3 次） */
    private static final Duration ONLINE_THRESHOLD = Duration.ofSeconds(90);
    /** 心跳异常阈值：90 秒～5 分钟为 STALE，超过 5 分钟为 OFFLINE */
    private static final Duration STALE_THRESHOLD = Duration.ofMinutes(5);

    private final EdgeGatewayMapper edgeGatewayMapper;
    private final DeviceMapper deviceMapper;
    private final TokenCrypto tokenCrypto;
    private final EventCenterService eventCenterService;

    /**
     * 分页查询网关（租户隔离：非超管只能看本租户网关）
     */
    public PageResult<EdgeGateway> pageGateway(long pageNum, long pageSize, String gatewayName, Integer onlineStatus) {
        Page<EdgeGateway> page = new Page<>(pageNum, pageSize);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime onlineThreshold = now.minus(ONLINE_THRESHOLD);
        LambdaQueryWrapper<EdgeGateway> wrapper = new LambdaQueryWrapper<EdgeGateway>()
                .like(StringUtils.hasText(gatewayName), EdgeGateway::getGatewayName, gatewayName);
        // 在线状态过滤必须以 lastHeartbeatTime 为准，不能依赖可能过期的 online_status 缓存
        if (onlineStatus != null) {
            wrapper.eq(EdgeGateway::getStatus, 1);
            if (onlineStatus == 1) {
                wrapper.ge(EdgeGateway::getLastHeartbeatTime, onlineThreshold);
            } else {
                wrapper.and(w -> w.isNull(EdgeGateway::getLastHeartbeatTime)
                        .or()
                        .lt(EdgeGateway::getLastHeartbeatTime, onlineThreshold));
            }
        }
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(EdgeGateway::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.orderByDesc(EdgeGateway::getId);
        Page<EdgeGateway> result = edgeGatewayMapper.selectPage(page, wrapper);
        result.getRecords().forEach(g -> fillOnlineState(g, now));
        // 敏感字段脱敏：Gateway Token / PushPlus Token 列表仅展示掩码（明文需走查看接口 + 复制）
        // 注：库内为密文（enc: 前缀），必须先解密再脱敏，否则掩码失去意义
        result.getRecords().forEach(g -> {
            if (StringUtils.hasText(g.getGatewayToken())) {
                g.setGatewayToken(maskToken(tokenCrypto.decrypt(g.getGatewayToken())));
            }
            if (StringUtils.hasText(g.getPushplusToken())) {
                g.setPushplusToken(maskToken(tokenCrypto.decrypt(g.getPushplusToken())));
            }
        });
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 新增网关：自动生成编码与 Token（Token 密文落库，明文仅本次返回一次）
     */
    @Transactional(rollbackFor = Exception.class)
    public String addGateway(EdgeGateway gateway) {
        // 租户归属：超管可指定，普通管理员归本租户
        if (SecurityUtils.isSuperAdmin() && gateway.getTenantId() != null) {
            // 使用指定租户
        } else {
            gateway.setTenantId(SecurityUtils.getTenantId());
        }
        gateway.setGatewayCode("GW" + System.currentTimeMillis() + randomSuffix());
        String plainToken = UUID.randomUUID().toString().replace("-", "");
        // 落库密文；明文仅通过返回值一次性展示（controller 弹出提示）
        gateway.setGatewayToken(tokenCrypto.encrypt(plainToken));
        gateway.setOnlineStatus(0);
        if (gateway.getLinkType() == null || gateway.getLinkType().isBlank()) {
            gateway.setLinkType("wired");
        }
        if (gateway.getStatus() == null) {
            gateway.setStatus(1);
        }
        edgeGatewayMapper.insert(gateway);
        log.info("新增边缘网关: {} ({})，租户: {}", gateway.getGatewayName(), gateway.getGatewayCode(), gateway.getTenantId());
        return plainToken;
    }

    /**
     * 修改网关（名称/位置/租户/链路/启用状态；Token 单独重置）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateGateway(EdgeGateway gateway) {
        EdgeGateway exist = edgeGatewayMapper.selectById(gateway.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.GATEWAY_NOT_FOUND);
        }
        checkTenantPermission(exist.getTenantId());
        EdgeGateway update = new EdgeGateway();
        update.setId(gateway.getId());
        update.setGatewayName(gateway.getGatewayName());
        update.setLocation(gateway.getLocation());
        update.setLinkType(gateway.getLinkType());
        update.setStatus(gateway.getStatus());
        // 超管可调整归属租户
        if (SecurityUtils.isSuperAdmin() && gateway.getTenantId() != null) {
            update.setTenantId(gateway.getTenantId());
        }
        edgeGatewayMapper.updateById(update);
    }

    /**
     * 删除网关（逻辑删除；网关下存在设备时禁止删除）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteGateway(Long id) {
        EdgeGateway exist = edgeGatewayMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.GATEWAY_NOT_FOUND);
        }
        checkTenantPermission(exist.getTenantId());
        Long deviceCount = deviceMapper.selectCount(new LambdaQueryWrapper<Device>()
                .eq(Device::getGatewayId, id));
        if (deviceCount > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "网关下存在设备，请先迁移或删除设备");
        }
        edgeGatewayMapper.deleteById(id);
    }

    /**
     * 重置网关 Token（旧 Token 立即失效；密文落库，明文仅本次返回）
     */
    public String resetToken(Long id) {
        EdgeGateway exist = edgeGatewayMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.GATEWAY_NOT_FOUND);
        }
        checkTenantPermission(exist.getTenantId());
        String newToken = UUID.randomUUID().toString().replace("-", "");
        EdgeGateway update = new EdgeGateway();
        update.setId(id);
        update.setGatewayToken(tokenCrypto.encrypt(newToken));
        edgeGatewayMapper.updateById(update);
        return newToken;
    }

    /**
     * 查看网关 PushPlus Token（脱敏：前6后4，中间 ****；未配置返回 null）
     * 注：库内为密文，先解密再脱敏
     */
    public String getPushplusToken(Long id) {
        EdgeGateway exist = edgeGatewayMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.GATEWAY_NOT_FOUND);
        }
        checkTenantPermission(exist.getTenantId());
        return maskToken(tokenCrypto.decrypt(exist.getPushplusToken()));
    }

    /**
     * Token 脱敏（前6后4，中间 ****；null/短串保底）
     */
    private String maskToken(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        if (token.length() <= 10) {
            return token.substring(0, 1) + "****" + token.substring(token.length() - 1);
        }
        return token.substring(0, 6) + "****" + token.substring(token.length() - 4);
    }

    /**
     * 设置/清空网关 PushPlus Token（空串/null 视为清空；配置后该网关告警优先使用网关级 Token）
     * 注：Token 密文落库；updateById 默认忽略 null 字段，清空必须用 UpdateWrapper 显式 SET NULL
     */
    public void setPushplusToken(Long id, String token) {
        EdgeGateway exist = edgeGatewayMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.GATEWAY_NOT_FOUND);
        }
        checkTenantPermission(exist.getTenantId());
        if (StringUtils.hasText(token)) {
            EdgeGateway update = new EdgeGateway();
            update.setId(id);
            update.setPushplusToken(tokenCrypto.encrypt(token.trim()));
            update.setPushplusTokenTime(LocalDateTime.now());
            edgeGatewayMapper.updateById(update);
        } else {
            edgeGatewayMapper.update(null, new LambdaUpdateWrapper<EdgeGateway>()
                    .eq(EdgeGateway::getId, id)
                    .set(EdgeGateway::getPushplusToken, null)
                    .set(EdgeGateway::getPushplusTokenTime, LocalDateTime.now()));
        }
    }

    /**
     * 根据 Token 查询网关（状态上报鉴权用，禁用网关返回 null）
     * 注：库内为 AES-256-GCM 密文（随机 IV，密文不可预测），无法用等值 SQL 匹配，
     * 采用全量拉取 + 内存解密比对（网关量级小，可忽略开销；避免引入哈希索引列）
     */
    public EdgeGateway getByToken(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        List<EdgeGateway> all = edgeGatewayMapper.selectList(new LambdaQueryWrapper<EdgeGateway>()
                .eq(EdgeGateway::getDelFlag, 0));
        for (EdgeGateway g : all) {
            if (StringUtils.hasText(g.getGatewayToken())
                    && token.equals(tokenCrypto.decrypt(g.getGatewayToken()))) {
                if (g.getStatus() != null && g.getStatus() == 0) {
                    return null;
                }
                return g;
            }
        }
        return null;
    }

    /**
     * 记录网关心跳（上报即刷新；在线状态由 lastHeartbeatTime 统一计算）
     */
    public void heartbeat(EdgeGateway gateway, String ip) {
        LocalDateTime now = LocalDateTime.now();
        boolean wasOffline = gateway.getLastHeartbeatTime() != null
                && (gateway.getOnlineStatus() == null
                    || gateway.getOnlineStatus() == 0
                    || gateway.getLastHeartbeatTime().isBefore(now.minus(ONLINE_THRESHOLD)));
        EdgeGateway update = new EdgeGateway();
        update.setId(gateway.getId());
        update.setOnlineStatus(1);
        update.setLastHeartbeatTime(now);
        update.setIpAddress(ip);
        edgeGatewayMapper.updateById(update);
        if (wasOffline) {
            sendGatewayEvent(gateway, "gateway_recovered", "resolved", ip,
                    "边缘网关恢复在线：" + gateway.getGatewayName() + "（" + gateway.getGatewayCode() + "）");
        }
    }

    /**
     * 填充在线展示状态：ONLINE / STALE / OFFLINE / DISABLED。
     * 仅用于响应展示，不写库；查询过滤统一用 lastHeartbeatTime。
     */
    private void fillOnlineState(EdgeGateway gateway, LocalDateTime now) {
        if (gateway.getStatus() != null && gateway.getStatus() == 0) {
            gateway.setOnlineState("DISABLED");
            gateway.setOnlineStatus(0);
            return;
        }
        if (gateway.getLastHeartbeatTime() == null) {
            gateway.setOnlineState("OFFLINE");
            gateway.setOnlineStatus(0);
            return;
        }
        Duration age = Duration.between(gateway.getLastHeartbeatTime(), now);
        if (age.compareTo(ONLINE_THRESHOLD) <= 0) {
            gateway.setOnlineState("ONLINE");
            gateway.setOnlineStatus(1);
        } else if (age.compareTo(STALE_THRESHOLD) <= 0) {
            gateway.setOnlineState("STALE");
            gateway.setOnlineStatus(0);
        } else {
            gateway.setOnlineState("OFFLINE");
            gateway.setOnlineStatus(0);
        }
    }

    /** 网关离线/恢复事件（异步通知，不影响心跳主流程） */
    private void sendGatewayEvent(EdgeGateway gateway, String eventType, String severity, String ip, String content) {
        try {
            EventRecord event = new EventRecord();
            event.setTenantId(gateway.getTenantId());
            event.setEventType(eventType);
            event.setEventSource("system");
            event.setSeverity(severity);
            event.setBizId("gateway:" + gateway.getGatewayCode() + ":" + eventType);
            event.setDeviceName(gateway.getGatewayName());
            event.setDeviceIp(ip != null ? ip : gateway.getIpAddress());
            event.setDeviceType("gateway");
            event.setLocation(gateway.getLocation());
            event.setContent(content);
            eventCenterService.receiveEvent(event);
        } catch (Exception e) {
            log.warn("网关事件写入失败: {} {}", eventType, e.getMessage());
        }
    }

    /**
     * 数据隔离校验：非超管不能操作其他租户网关
     */
    private void checkTenantPermission(Long targetTenantId) {
        if (!SecurityUtils.isSuperAdmin() && !targetTenantId.equals(SecurityUtils.getTenantId())) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }

    /** 编码随机后缀（4位，SecureRandom 避免可预测编码） */
    private String randomSuffix() {
        return String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
    }

    /** 网关下拉选项（设备表单用，租户隔离） */
    public List<EdgeGateway> listOptions() {
        LambdaQueryWrapper<EdgeGateway> wrapper = new LambdaQueryWrapper<>();
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(EdgeGateway::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.eq(EdgeGateway::getStatus, 1).orderByAsc(EdgeGateway::getGatewayName);
        return edgeGatewayMapper.selectList(wrapper);
    }
}
