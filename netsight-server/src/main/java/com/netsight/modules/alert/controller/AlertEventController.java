package com.netsight.modules.alert.controller;

import com.netsight.common.core.PageResult;
import com.netsight.common.core.R;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.service.EventCenterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 事件中心控制器（告警中心 - 事件记录）
 */
@Slf4j
@RestController
@RequestMapping("/alert/event")
@RequiredArgsConstructor
public class AlertEventController {

    private final EventCenterService eventCenterService;

    /**
     * 事件分页查询
     * GET /alert/event/list?pageNum=1&pageSize=10&eventType=&severity=&status=
     */
    @PreAuthorize("hasRole('super_admin') or hasAuthority('alert:event:list')")
    @GetMapping("/list")
    public R<PageResult<EventRecord>> list(@RequestParam(defaultValue = "1") long pageNum,
                                           @RequestParam(defaultValue = "10") long pageSize,
                                           @RequestParam(required = false) String eventType,
                                           @RequestParam(required = false) String severity,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) Long tenantId) {
        return R.ok(eventCenterService.pageEvent(pageNum, pageSize, eventType, severity, status, tenantId));
    }

    /**
     * 操作日志分页查询
     * GET /alert/event/operation-log?pageNum=1&pageSize=10&keyword=
     */
    @PreAuthorize("hasRole('super_admin') or hasAuthority('alert:event:operation')")
    @GetMapping("/operation-log")
    public R<PageResult<EventRecord>> operationLog(@RequestParam(defaultValue = "1") long pageNum,
                                                    @RequestParam(defaultValue = "10") long pageSize,
                                                    @RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) Long tenantId) {
        return R.ok(eventCenterService.pageOperationLog(pageNum, pageSize, keyword, tenantId));
    }
}
