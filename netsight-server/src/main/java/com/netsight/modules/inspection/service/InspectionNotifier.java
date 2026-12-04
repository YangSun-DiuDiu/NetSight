package com.netsight.modules.inspection.service;

import com.netsight.modules.inspection.entity.InspectionTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/**
 * 点检任务通知服务（Task 2 编译空壳，Task 3 填充真实组装与 afterCommit 接线）。
 * 与点检事务解耦：本类不写库，只组装变量、构造联系人、调用通道中心 dispatch。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionNotifier {

    /**
     * 任务生成后通知执行人。空壳实现占位，Task 3 补充模板查询、联系人解析与通道发送。
     */
    public void notifyTaskGenerated(InspectionTask task, String planName, int deviceCount, LocalDate planDate) {
        // 占位：Task 3 实现真实通知组装与发送
    }
}
