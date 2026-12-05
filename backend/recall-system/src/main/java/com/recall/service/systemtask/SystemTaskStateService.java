package com.recall.service.systemtask;

import com.recall.enums.SystemTaskKey;

/**
 * 系统任务开关 Service。
 * <p>
 * 同用户同任务一条记录；没有记录视为启用（默认开）。
 *
 * @author recall
 */
public interface SystemTaskStateService {

    /**
     * 任务是否启用（无记录默认启用）。
     *
     * @param userId 用户
     * @param key    任务
     * @return true=启用
     */
    boolean isEnabled(Long userId, SystemTaskKey key);

    /**
     * 设置任务开关。
     *
     * @param userId  用户
     * @param key     任务
     * @param enabled 是否启用
     */
    void setEnabled(Long userId, SystemTaskKey key, boolean enabled);
}
