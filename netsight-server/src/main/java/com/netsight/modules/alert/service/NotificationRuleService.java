package com.netsight.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.message.BizTypeRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 通知路由规则服务（自动发送策略）
 * 管理员按业务类型配置：事件类型 → 接收人策略 → 绑定消息模板
 * 事件中心按 event_type 匹配启用的规则完成路由
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationRuleService {

    /** 默认发送频率：同一告警 24 小时内只发送一次（分钟）。 */
    public static final int DEFAULT_SEND_INTERVAL_MINUTES = 1440;
    /** 发送频率上限：7 天（分钟）。 */
    public static final int MAX_SEND_INTERVAL_MINUTES = 10080;

    private final NotificationRuleMapper ruleMapper;

    /**
     * 分页查询规则（租户隔离）
     */
    public PageResult<NotificationRule> pageRule(long pageNum, long pageSize, String ruleName, String eventType, Integer enabled, Long tenantId) {
        Page<NotificationRule> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<NotificationRule> wrapper = new LambdaQueryWrapper<NotificationRule>()
                .like(StringUtils.hasText(ruleName), NotificationRule::getRuleName, ruleName)
                .eq(StringUtils.hasText(eventType), NotificationRule::getEventType, eventType)
                .eq(enabled != null, NotificationRule::getEnabled, enabled);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(NotificationRule::getTenantId, SecurityUtils.getTenantId());
        } else if (tenantId != null) {
            wrapper.eq(NotificationRule::getTenantId, tenantId);
        }
        wrapper.orderByDesc(NotificationRule::getId);
        Page<NotificationRule> result = ruleMapper.selectPage(page, wrapper);
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 新增规则（默认归当前租户）
     */
    public void addRule(NotificationRule rule) {
        if (SecurityUtils.isSuperAdmin()) {
            if (rule.getTenantId() == null) {
                rule.setTenantId(SecurityUtils.getTenantId());
            }
        } else {
            rule.setTenantId(SecurityUtils.getTenantId());
        }
        validateEventType(rule.getEventType());
        validateDuplicateEnabled(rule.getTenantId(), rule.getEventType(), null);
        if (rule.getEnabled() == null) {
            rule.setEnabled(1);
        }
        if (rule.getSendIntervalMinutes() == null) {
            rule.setSendIntervalMinutes(DEFAULT_SEND_INTERVAL_MINUTES);
        }
        validateSendInterval(rule.getSendIntervalMinutes());
        ruleMapper.insert(rule);
    }

    /**
     * 修改规则（仅本租户；禁止篡改租户归属，防跨租户覆盖）
     */
    public void updateRule(NotificationRule rule) {
        NotificationRule exist = ruleMapper.selectById(rule.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则不存在");
        }
        checkTenantPermission(exist.getTenantId());
        validateEventType(rule.getEventType());
        validateDuplicateEnabled(exist.getTenantId(), rule.getEventType(), rule.getId());
        // 发送频率：未传（旧前端/局部更新）沿用库内值；库内也为空则回退默认 24 小时
        if (rule.getSendIntervalMinutes() == null) {
            rule.setSendIntervalMinutes(exist.getSendIntervalMinutes() == null
                    ? DEFAULT_SEND_INTERVAL_MINUTES : exist.getSendIntervalMinutes());
        }
        validateSendInterval(rule.getSendIntervalMinutes());
        // 【加固】强制租户一致：updateById 时即使请求体带 tenantId 也不允许改归属
        rule.setTenantId(exist.getTenantId());
        ruleMapper.updateById(rule);
    }

    /**
     * 删除规则（仅本租户）
     */
    public void deleteRule(Long id) {
        NotificationRule exist = ruleMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则不存在");
        }
        checkTenantPermission(exist.getTenantId());
        ruleMapper.deleteById(id);
    }

    /**
     * 查询租户下启用的规则列表（事件中心匹配用，按规则ID倒序，命中最新配置）
     */
    public List<NotificationRule> listEnabledRules(Long tenantId) {
        return ruleMapper.selectList(new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getEnabled, 1)
                .eq(NotificationRule::getTenantId, tenantId)
                .orderByDesc(NotificationRule::getId));
    }

    /**
     * 解析接收人策略 → 通知联系人 ID 列表。
     * 新格式严格 JSON：{"type":"fixed","contactIds":[1,2]}；
     * 兼容历史非标准格式 {type: fixed, contactIds: [1]}（键名无引号），
     * 统一委托 {@link NotificationStrategyParser} 宽松提取，避免解析失败被吞成空接收人。
     * 发送时按 contactIds 查联系人，再按通道分别解析 mobile/openid。
     */
    public List<Long> parseContactIds(NotificationRule rule) {
        if (rule == null || !StringUtils.hasText(rule.getReceiverStrategyJson())) {
            return List.of();
        }
        return NotificationStrategyParser.parseContactIds(rule.getReceiverStrategyJson());
    }

    /** v6 仅允许设备离线事件规则。 */
    private void validateEventType(String eventType) {
        if (!BizTypeRegistry.DEVICE_OFFLINE.equals(eventType)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "当前仅支持设备离线通知规则");
        }
    }

    /** 发送频率合法范围：0（不限制）或 1~10080 分钟（7 天）。 */
    private void validateSendInterval(Integer minutes) {
        if (minutes == null || minutes < 0 || minutes > MAX_SEND_INTERVAL_MINUTES) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "发送频率需在 0~" + MAX_SEND_INTERVAL_MINUTES + " 分钟之间（0 表示不限制）");
        }
    }

    /**
     * 重复启用校验：同租户同事件类型不允许存在另一条启用规则；update 时排除自身。
     */
    private void validateDuplicateEnabled(Long tenantId, String eventType, Long excludeId) {
        LambdaQueryWrapper<NotificationRule> wrapper = new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getTenantId, tenantId)
                .eq(NotificationRule::getEventType, eventType)
                .eq(NotificationRule::getEnabled, 1);
        if (excludeId != null) {
            wrapper.ne(NotificationRule::getId, excludeId);
        }
        Long count = ruleMapper.selectCount(wrapper);
        if (count != null && count > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "该事件类型已存在启用规则");
        }
    }

    /**
     * 数据隔离校验（targetTenantId 为 null 属脏数据，一并拦截防 NPE/越权）
     */
    private void checkTenantPermission(Long targetTenantId) {
        if (!SecurityUtils.isSuperAdmin()
                && (targetTenantId == null || !targetTenantId.equals(SecurityUtils.getTenantId()))) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }
}
