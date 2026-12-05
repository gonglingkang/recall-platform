package com.recall.service.systemtask;

import com.recall.entity.systemtask.TaskRunLog;
import com.recall.enums.SystemTaskKey;

import java.time.LocalDateTime;

/**
 * 系统任务执行记录 Service。
 *
 * @author recall
 */
public interface TaskRunLogService {

    /**
     * 记录一次执行。
     *
     * @param userId      用户
     * @param key         任务
     * @param triggerType 触发方式: 1自动 2手动
     * @param status      状态: 1运行中 2成功 3失败
     * @param message     结果摘要/失败原因
     * @param startedAt   开始时间
     * @param endedAt     结束时间（运行中为 null）
     */
    void record(Long userId, SystemTaskKey key, int triggerType, int status, String message,
                LocalDateTime startedAt, LocalDateTime endedAt);

    /**
     * 查询某任务最近一次执行记录。
     *
     * @param userId 用户
     * @param key    任务
     * @return 最近记录；从未执行返回 null
     */
    TaskRunLog latest(Long userId, SystemTaskKey key);
}
