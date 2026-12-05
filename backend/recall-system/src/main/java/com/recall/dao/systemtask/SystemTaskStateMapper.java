package com.recall.dao.systemtask;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.recall.entity.systemtask.SystemTaskState;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统任务开关 Mapper（归属 SystemTaskStateService）。
 *
 * @author recall
 */
@Mapper
public interface SystemTaskStateMapper extends BaseMapper<SystemTaskState> {
}
