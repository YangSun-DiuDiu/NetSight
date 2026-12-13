package com.netsight.modules.alert.controller;

import com.netsight.common.core.PageResult;
import com.netsight.common.core.R;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.service.NotificationLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 发送日志控制器（告警中心 - 发送日志）
 * <p>日志一行对应一个接收人，记录平台场景、受理状态、平台消息ID、错误码与请求/响应快照。
 */
@Slf4j
@RestController
@RequestMapping("/alert/log")
@RequiredArgsConstructor
public class NotificationLogController {

    private final NotificationLogService logService;

    /**
     * 发送日志分页查询。
     *
     * @param eventType 业务/事件类型关键字（同时模糊匹配 biz_type 与历史 event_type 列）
     * @param sceneCode 平台场景码
     * @param receiver  接收人（手机号已掩码，模糊匹配）
     * @param errorCode 错误码（平台 4xxxxx/5xxxxx 或本地 LOCAL_*）
     */
    @PreAuthorize("hasRole('super_admin') or hasAuthority('alert:log:list')")
    @GetMapping("/list")
    public R<PageResult<NotificationLog>> list(@RequestParam(defaultValue = "1") long pageNum,
                                               @RequestParam(defaultValue = "10") long pageSize,
                                               @RequestParam(required = false) String eventType,
                                               @RequestParam(required = false) String channelType,
                                               @RequestParam(required = false) String sceneCode,
                                               @RequestParam(required = false) String receiver,
                                               @RequestParam(required = false) String errorCode,
                                               @RequestParam(required = false) String platformStatus,
                                               @RequestParam(required = false) Integer success,
                                               @RequestParam(required = false) Long tenantId) {
        return R.ok(logService.pageLog(pageNum, pageSize, eventType, channelType,
                sceneCode, receiver, errorCode, platformStatus, success, tenantId));
    }
}
