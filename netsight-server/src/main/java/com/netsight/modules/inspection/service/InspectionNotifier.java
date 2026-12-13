package com.netsight.modules.inspection.service;

import com.netsight.modules.alert.message.BizTypeRegistry;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 点检任务通知：任务生成后给负责人发一条短信（平台场景 TICKET_CREATED）。
 * <p>接收人取 {@code sys_user.phone}；负责人为空或无手机号则不发（不报错，避免定时任务噪声）。
 * <p>变量契约：planName / deviceCount(INT) / planDate，与平台模板严格一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InspectionNotifier {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final MessageDispatchService dispatchService;
    private final SysUserMapper userMapper;

    /** 异步执行：调用方在事务提交后触发，不阻塞任务生成接口。 */
    @Async("eventExecutor")
    public void notifyAssignee(InspectionTask task, int deviceCount) {
        if (task == null || task.getAssigneeId() == null) {
            log.debug("点检任务[{}]无负责人，跳过通知", task == null ? null : task.getTaskNo());
            return;
        }
        SysUser user;
        try {
            user = userMapper.selectByIdIgnoreTenant(task.getAssigneeId());
        } catch (Exception e) {
            log.warn("点检任务[{}]查负责人失败 assigneeId={}: {}",
                    task.getTaskNo(), task.getAssigneeId(), e.getMessage());
            return;
        }
        if (user == null || !StringUtils.hasText(user.getPhone())) {
            log.info("点检任务[{}]负责人[{}]无手机号，跳过通知", task.getTaskNo(),
                    user == null ? task.getAssigneeName() : user.getRealName());
            return;
        }

        MessageContext ctx = MessageContext.builder(BizTypeRegistry.INSPECTION_NOTICE,
                        task.getTenantId(), task.getTaskNo())
                .title("点检任务通知")
                .put("plan_name", task.getPlanName())
                .put("device_count", String.valueOf(deviceCount))
                .put("plan_date", task.getPlanDate() == null ? "" : task.getPlanDate().format(DATE_FMT))
                .put("assignee_name", user.getRealName())
                .build();
        dispatchService.dispatchDirect(ctx, List.of(user.getPhone()));
    }
}
