package com.recall.service.systemtask.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.recall.dao.systemtask.TaskRunLogMapper;
import com.recall.entity.systemtask.TaskRunLog;
import com.recall.enums.SystemTaskKey;
import com.recall.service.systemtask.TaskRunLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 系统任务执行记录实现（TaskRunLogMapper 唯一归属）。
 *
 * @author recall
 */
@Service
@RequiredArgsConstructor
public class TaskRunLogServiceImpl implements TaskRunLogService {

    private final TaskRunLogMapper taskRunLogMapper;

    @Override
    public void record(Long userId, SystemTaskKey key, int triggerType, int status, String message,
                       LocalDateTime startedAt, LocalDateTime endedAt) {
        TaskRunLog logRow = new TaskRunLog();
        logRow.setUserId(userId);
        logRow.setTaskKey(key.name());
        logRow.setTriggerType(triggerType);
        logRow.setStatus(status);
        logRow.setMessage(truncate(message));
        logRow.setStartedAt(startedAt);
        logRow.setEndedAt(endedAt);
        taskRunLogMapper.insert(logRow);
    }

    @Override
    public TaskRunLog latest(Long userId, SystemTaskKey key) {
        return taskRunLogMapper.selectOne(new LambdaQueryWrapper<TaskRunLog>()
                .eq(TaskRunLog::getUserId, userId)
                .eq(TaskRunLog::getTaskKey, key.name())
                .orderByDesc(TaskRunLog::getId)
                .last("LIMIT 1"));
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
