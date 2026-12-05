package com.recall.service.systemtask;

import com.recall.enums.SystemTaskKey;
import com.recall.service.systemtask.SystemTaskStateService;
import com.recall.service.systemtask.TaskRunLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.function.Supplier;

/**
 * 定时任务统一包装：开关判断 + 执行记录。
 * <p>
 * 只依赖开关与日志两个 Service，不依赖各业务 Service，避免与 Job 形成循环依赖。
 *
 * @author recall
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemTaskLogSupport {

    private final SystemTaskStateService stateService;
    private final TaskRunLogService logService;

    /**
     * 执行一个自动任务：停用则跳过；成功/失败都写执行记录。异常继续抛出给 Job 自行处理。
     *
     * @param key     任务
     * @param userId  归属用户
     * @param action  实际动作，返回结果摘要
     */
    public void runAuto(SystemTaskKey key, Long userId, Supplier<String> action) {
        if (!stateService.isEnabled(userId, key)) {
            log.info("系统任务已停用，跳过: key={}, userId={}", key.name(), userId);
            return;
        }
        LocalDateTime start = LocalDateTime.now();
        try {
            String message = action.get();
            logService.record(userId, key, 1, 2, message, start, LocalDateTime.now());
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            logService.record(userId, key, 1, 3, message, start, LocalDateTime.now());
            throw e;
        }
    }

    /** 手动执行：不受开关限制，记录触发方式为手动 */
    public void runManual(SystemTaskKey key, Long userId, Supplier<String> action) {
        LocalDateTime start = LocalDateTime.now();
        try {
            String message = action.get();
            logService.record(userId, key, 2, 2, message, start, LocalDateTime.now());
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            logService.record(userId, key, 2, 3, message, start, LocalDateTime.now());
            throw e;
        }
    }
}
