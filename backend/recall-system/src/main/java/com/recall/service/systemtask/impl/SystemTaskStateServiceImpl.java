package com.recall.service.systemtask.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.recall.dao.systemtask.SystemTaskStateMapper;
import com.recall.entity.systemtask.SystemTaskState;
import com.recall.enums.SystemTaskKey;
import com.recall.service.systemtask.SystemTaskStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 系统任务开关实现（SystemTaskStateMapper 唯一归属）。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SystemTaskStateServiceImpl implements SystemTaskStateService {

    private final SystemTaskStateMapper systemTaskStateMapper;

    @Override
    public boolean isEnabled(Long userId, SystemTaskKey key) {
        SystemTaskState state = find(userId, key);
        return state == null || !Boolean.FALSE.equals(state.getEnabled());
    }

    @Override
    public void setEnabled(Long userId, SystemTaskKey key, boolean enabled) {
        SystemTaskState state = find(userId, key);
        if (state == null) {
            state = new SystemTaskState();
            state.setUserId(userId);
            state.setTaskKey(key.name());
            state.setEnabled(enabled);
            systemTaskStateMapper.insert(state);
        } else {
            state.setEnabled(enabled);
            systemTaskStateMapper.updateById(state);
        }
        log.info("系统任务开关: userId={}, key={}, enabled={}", userId, key.name(), enabled);
    }

    private SystemTaskState find(Long userId, SystemTaskKey key) {
        return systemTaskStateMapper.selectOne(new LambdaQueryWrapper<SystemTaskState>()
                .eq(SystemTaskState::getUserId, userId)
                .eq(SystemTaskState::getTaskKey, key.name())
                .last("LIMIT 1"));
    }
}
