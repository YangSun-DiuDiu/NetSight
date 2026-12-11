package com.netsight.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.config.PushWebSocketHandler;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.event.AlertEvent;
import com.netsight.modules.alert.mapper.EventRecordMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.BizTypeRegistry;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.mapper.SysTenantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 事件中心（事件驱动 + 规则路由）
 * 职责：事件统一接入入库 → 按归一化 bizType 匹配路由规则 → 去重限流 → 按规则绑定模板单次派发
 * 业务、事件、消息模型三层解耦：业务只上报事件，事件中心不关心通道实现，派发服务不关心事件来源
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventCenterService {

    private static final String DEDUP_KEY_PREFIX = "netsight:event:dedup:";

    /**
     * 去重窗口：同一 biz_id + bizType（归一化业务类型）在该窗口内只发送一次。
     * 此前为 5 分钟 —— 设备持续离线时 AlertManager 周期性重复推送，每 5 分钟重发一次相同内容，
     * 长时间累积触发 PushPlus 等第三方通道"相同内容/频率过快"风控（code=999）导致后续全部拒收。
     * 改为 24 小时：设备持续离线期间只通知一次；设备恢复事件到达时清除对应去重键，
     * 保证"恢复后再离线"能再次通知。
     */
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final EventRecordMapper eventMapper;
    private final NotificationRuleService ruleService;
    private final NotificationLogService logService;
    private final StringRedisTemplate redisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final SysTenantMapper tenantMapper;
    private final NotificationContactService contactService;
    /** 统一消息派发服务：按规则模板单次派发的唯一入口。 */
    private final MessageDispatchService dispatchService;
    /**
     * 自身代理（@Async 走 Spring AOP 代理，同类内部调用 this.asyncProcess() 会绕过代理导致同步执行）：
     * receiveEvent 必须通过代理调用 asyncProcess，才能落到 eventExecutor 线程池异步处理，
     * 否则 /alert/push 会阻塞到通知发送完成（PushPlus 重试时可达 10s+，导致边缘网关请求超时重复补传）。
     */
    private final ObjectProvider<EventCenterService> selfProvider;
    /** 规则绑定模板加载（异步线程无租户上下文，使用 @InterceptorIgnore 方法并显式校验租户） */
    private final NotificationTemplateMapper templateMapper;

    /**
     * 事件统一接入（同步入库，异步处理，不阻塞业务）
     * webhook / 业务模块均调用此入口
     * REQUIRES_NEW：从业务事务内调用时立即提交，确保异步处理能读到事件
     *
     * @param event 事件（tenantId 必须已赋值）
     * @return 事件ID
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Long receiveEvent(EventRecord event) {
        if (event.getTenantId() == null) {
            event.setTenantId(1L);
        }
        if (!StringUtils.hasText(event.getEventType())) {
            throw new ServiceException(ResultCode.PARAM_ERROR);
        }
        if (event.getStatus() == null) {
            event.setStatus("pending");
        }
        if (event.getRetryCount() == null) {
            event.setRetryCount(0);
        }
        eventMapper.insert(event);
        Long eventId = event.getId();
        // 异步处理必须等事务提交后再触发：REQUIRES_NEW 的提交发生在方法返回后，
        // 若在事务内直接调用，异步线程 selectById 可能读不到未提交的事件而直接返回，
        // 事件会永久停留在 pending。注册 afterCommit 回调可消除该竞态。
        Runnable dispatch = () -> selfProvider.getObject().asyncProcess(eventId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }
        return eventId;
    }

    /**
     * 异步处理事件：恢复清键 → 业务类型归一化 → 规则匹配 → 模板校验 → 去重 → 按规则模板单次派发 → 状态回写
     */
    @Async("eventExecutor")
    public void asyncProcess(Long eventId) {
        EventRecord event = eventMapper.selectById(eventId);
        if (event == null) {
            return;
        }
        try {
            // 0. 发布告警事件（业务模块联动：工单自动生成 / 设备恢复归档等）
            try {
                eventPublisher.publishEvent(new AlertEvent(event));
            } catch (Exception e) {
                log.error("发布告警事件异常 eventId={}: {}", eventId, e.getMessage());
            }

            // 0.5 设备/网关恢复事件：清除该设备离线去重键，确保"恢复后再离线"能再次通知
            if (("device_recovered".equals(event.getEventType())
                    || "gateway_recovered".equals(event.getEventType()))
                    && StringUtils.hasText(event.getBizId())) {
                try {
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":" + BizTypeRegistry.DEVICE_OFFLINE);
                    // 兼容旧版本遗留的外线异常去重键（一次性清理，新链路不再写入）
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":device_line_abnormal");
                    // 兼容旧版本 gateway_offline 原始事件类型键（旧代码用 event.getEventType() 拼键，
                    // 网关离线事件旧键为 :gateway_offline；新链路统一写 :device_offline）
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":gateway_offline");
                    log.info("事件[{}]设备恢复，已清除离线去重键 bizId={}", eventId, event.getBizId());
                } catch (Exception e) {
                    log.warn("清除去重键失败 bizId={}: {}", event.getBizId(), e.getMessage());
                }
            }

            EventRecord update = new EventRecord();
            update.setId(eventId);
            update.setStatus("processing");
            eventMapper.updateById(update);

            // 1. 业务类型归一化：仅设备离线（含网关离线）进入规则匹配；其余事件只入库不发送
            String bizType = BizTypeRegistry.bizTypeOf(event.getEventType());
            if (bizType == null) {
                markEvent(eventId, "sent", null, null);
                log.info("事件[{}]{}不属于通知业务类型，仅记录不发送", eventId, event.getEventType());
                return;
            }
            if (!BizTypeRegistry.DEVICE_OFFLINE.equals(bizType)) {
                markEvent(eventId, "sent", null, null);
                log.info("事件[{}]{}不属于设备离线通知业务，仅记录不发送", eventId, event.getEventType());
                return;
            }

            // 2. 规则匹配：租户内启用规则，event_type 与归一化业务类型相等（v6 无条件匹配）
            List<NotificationRule> rules = ruleService.listEnabledRules(event.getTenantId());
            List<NotificationRule> matched = rules.stream()
                    .filter(r -> bizType.equals(r.getEventType()))
                    .toList();
            if (matched.isEmpty()) {
                markEvent(eventId, "sent", null, null);
                log.info("事件[{}]{}无匹配路由规则，仅记录不发送", eventId, event.getEventType());
                return;
            }
            NotificationRule rule = matched.get(0);

            // 3. 先校验规则绑定模板（失效则落失败日志，不写去重键，便于管理员修复后重试）
            MessageContext ctx = buildMessageContext(event, bizType, rule);
            NotificationTemplate template = rule.getTemplateId() == null ? null
                    : templateMapper.selectByIdIgnoreTenant(rule.getTemplateId(), event.getTenantId()); // R12 两参
            if (!isUsableBoundTemplate(template, event.getTenantId())) {
                String reason = "规则绑定的模板不存在、跨租户、已停用或未配置渠道实例";
                dispatchService.recordFailure(ctx, reason);
                markEvent(eventId, "failed", rule.getId(), rule.getRuleName());
                log.warn("事件[{}]规则[{}]绑定模板失效：{}", eventId, rule.getId(), reason);
                return;
            }

            // 4. 解析接收人（异步线程无租户上下文，显式带事件租户防跨租户）
            List<Long> contactIds = ruleService.parseContactIds(rule);
            List<NotificationContact> contacts = contactService.resolveContacts(contactIds, event.getTenantId());

            // 5. 去重限流：同一 biz_id + 业务类型 24h 内只发送一次
            boolean deduped = false;
            if (StringUtils.hasText(event.getBizId())) {
                String dedupKey = DEDUP_KEY_PREFIX + event.getBizId() + ":" + bizType;
                Boolean first = redisTemplate.opsForValue().setIfAbsent(dedupKey, "1", DEDUP_TTL);
                deduped = first != null && !first;
            }
            if (deduped) {
                markEvent(eventId, "sent", rule.getId(), rule.getRuleName());
                log.info("事件[{}]命中去重（bizId={} 24小时内已发送），跳过发送", eventId, event.getBizId());
                return;
            }

            // 6. 按规则绑定的模板行单次派发（D1：规则→模板→渠道 1:1:1，不遍历多模板）
            List<NotificationLog> logs = dispatchService.dispatchWithTemplate(ctx, template, contacts);

            // 7. 状态回写
            long failCount = logs.stream().filter(l -> l.getSuccess().equals(0)).count();
            String status = failCount == 0 ? "sent" : (failCount == logs.size() ? "failed" : "part_failed");
            markEvent(eventId, status, rule.getId(), rule.getRuleName());
            log.info("事件[{}]{}处理完成，发送日志{}条，失败{}条",
                    eventId, event.getEventType(), logs.size(), failCount);

            // 8. 实时推送：新告警事件广播（大屏/告警中心实时刷新）
            try {
                PushWebSocketHandler.broadcast("event", Map.of(
                        "eventId", eventId, "eventType", event.getEventType(),
                        "severity", event.getSeverity() == null ? "" : event.getSeverity(),
                        "deviceName", event.getDeviceName() == null ? "" : event.getDeviceName(),
                        "deviceIp", event.getDeviceIp() == null ? "" : event.getDeviceIp(),
                        "status", status, "content", event.getContent() == null ? "" : event.getContent()));
            } catch (Exception ignored) {
                // 推送失败不影响主流程
            }
        } catch (Exception e) {
            log.error("事件[{}]异步处理异常: {}", eventId, e.getMessage(), e);
            markEvent(eventId, "failed", null, null);
        }
    }

    /** 规则绑定模板必须：存在、同租户、启用、已绑渠道实例、业务类型为 device_offline。 */
    private boolean isUsableBoundTemplate(NotificationTemplate tpl, Long tenantId) {
        return tpl != null
                && tenantId != null && tenantId.equals(tpl.getTenantId())
                && tpl.getEnabled() != null && tpl.getEnabled() == 1
                && tpl.getChannelId() != null
                && BizTypeRegistry.DEVICE_OFFLINE.equals(tpl.getTemplateCode());
    }

    /**
     * 组装模板变量（事件字段 + labels + time）
     */
    private Map<String, Object> buildVars(EventRecord event) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("device_name", nullToEmpty(event.getDeviceName()));
        vars.put("device_ip", nullToEmpty(event.getDeviceIp()));
        vars.put("device_type", nullToEmpty(event.getDeviceType()));
        vars.put("location", nullToEmpty(event.getLocation()));
        // device_location 为存量模板字面键备份；统一模型上下文组装时会剔除该别名键，规范字典只留 snake_case。
        vars.put("device_location", nullToEmpty(event.getLocation()));
        vars.put("severity", nullToEmpty(event.getSeverity()));
        vars.put("event_type", nullToEmpty(event.getEventType()));
        vars.put("biz_id", nullToEmpty(event.getBizId()));
        vars.put("tenant_name", resolveTenantName(event.getTenantId()));
        vars.put("time", event.getCreateTime() == null ? ""
                : event.getCreateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        // labels 合并进变量
        if (StringUtils.hasText(event.getLabelsJson())) {
            try {
                Map<String, Object> labels = objectMapper.readValue(event.getLabelsJson(), new TypeReference<>() {
                });
                labels.forEach(vars::putIfAbsent);
            } catch (Exception ignored) {
            }
        }
        return vars;
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /**
     * 组装统一消息上下文（设备类事件上下文）：变量只写 snake_case，labels_json 合并保留；
     * 不设 jumpUrl——跳转行为仍由模板行/通道 config 决定，避免 H5 路径口径漂移。
     * 同时透传事件ID/原始事件类型/命中规则快照，供发送日志落库审计（spec §3.4）。
     */
    private MessageContext buildMessageContext(EventRecord event, String bizType, NotificationRule rule) {
        MessageContext.Builder builder = MessageContext.builder(bizType, event.getTenantId(), event.getBizId())
                .eventId(event.getId())
                .eventType(event.getEventType())
                .ruleId(rule == null ? null : rule.getId())
                .ruleName(rule == null ? null : rule.getRuleName())
                .title(nullToEmpty(event.getContent()))
                .severity(nullToEmpty(event.getSeverity()));
        Map<String, Object> vars = buildVars(event);
        vars.forEach((k, v) -> {
            // device_location 为存量模板字面键备份，统一模型上下文只保留规范 snake_case（location）
            if ("device_location".equals(k)) {
                return;
            }
            builder.put(k, v == null ? "" : String.valueOf(v));
        });
        builder.put("severity_text", severityText(event.getSeverity()));
        return builder.build();
    }

    /** 告警级别英文码 → 中文文案（模板 {{severity_text}} 占位符使用）。 */
    private String severityText(String severity) {
        if (severity == null) {
            return "";
        }
        return switch (severity) {
            case "critical" -> "严重";
            case "warning" -> "警告";
            case "info" -> "信息";
            default -> severity;
        };
    }

    /**
     * 按租户 ID 解析租户名称（sys_tenant 为系统表，不受租户拦截；查不到/异常兜底空串）
     */
    private String resolveTenantName(Long tenantId) {
        if (tenantId == null) {
            return "";
        }
        try {
            SysTenant tenant = tenantMapper.selectById(tenantId);
            return tenant == null ? "" : nullToEmpty(tenant.getTenantName());
        } catch (Exception e) {
            log.warn("解析租户名称失败 tenantId={}: {}", tenantId, e.getMessage());
            return "";
        }
    }

    /**
     * 回写事件状态/规则/渲染内容
     */
    private void markEvent(Long eventId, String status, Long ruleId, String ruleName) {
        EventRecord update = new EventRecord();
        update.setId(eventId);
        update.setStatus(status);
        update.setRuleId(ruleId);
        update.setRuleName(ruleName);
        eventMapper.updateById(update);
    }

    /**
     * 分页查询事件（租户隔离）
     * 默认过滤掉 user_operation 类型的操作日志（操作日志单独在"操作日志"页面查看）
     */
    public PageResult<EventRecord> pageEvent(long pageNum, long pageSize, String eventType, String severity, String status, Long tenantId) {
        Page<EventRecord> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<EventRecord> wrapper = new LambdaQueryWrapper<EventRecord>()
                .eq(StringUtils.hasText(eventType), EventRecord::getEventType, eventType)
                .eq(StringUtils.hasText(severity), EventRecord::getSeverity, severity)
                .eq(StringUtils.hasText(status), EventRecord::getStatus, status);
        // 默认过滤掉操作日志（user_operation），除非显式指定 eventType
        if (!StringUtils.hasText(eventType)) {
            wrapper.ne(EventRecord::getEventType, "user_operation");
        }
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(EventRecord::getTenantId, SecurityUtils.getTenantId());
        } else if (tenantId != null) {
            wrapper.eq(EventRecord::getTenantId, tenantId);
        }
        wrapper.orderByDesc(EventRecord::getId);
        Page<EventRecord> result = eventMapper.selectPage(page, wrapper);
        // 回显日志数（批量，避免循环查库）
        if (!result.getRecords().isEmpty()) {
            List<Long> eventIds = result.getRecords().stream().map(EventRecord::getId).toList();
            List<NotificationLog> logs = logService.listByEventIds(eventIds);
            Map<Long, Long> countMap = new HashMap<>();
            logs.forEach(l -> countMap.merge(l.getEventId(), 1L, Long::sum));
            result.getRecords().forEach(e -> e.setLogCount(countMap.getOrDefault(e.getId(), 0L).intValue()));
        }
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 分页查询操作日志（租户隔离）
     * 专门查询 event_type = 'user_operation' 的记录
     */
    public PageResult<EventRecord> pageOperationLog(long pageNum, long pageSize, String keyword, Long tenantId) {
        Page<EventRecord> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<EventRecord> wrapper = new LambdaQueryWrapper<EventRecord>()
                .eq(EventRecord::getEventType, "user_operation");
        // 关键字搜索：模块名/操作内容/URI
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(EventRecord::getDeviceName, keyword)
                    .or().like(EventRecord::getContent, keyword)
                    .or().like(EventRecord::getLocation, keyword));
        }
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(EventRecord::getTenantId, SecurityUtils.getTenantId());
        } else if (tenantId != null) {
            wrapper.eq(EventRecord::getTenantId, tenantId);
        }
        wrapper.orderByDesc(EventRecord::getId);
        Page<EventRecord> result = eventMapper.selectPage(page, wrapper);
        return PageResult.of(result.getTotal(), result.getRecords());
    }
}
