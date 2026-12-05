package com.recall.dao.systemtask;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.recall.entity.systemtask.TaskRunLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统任务执行记录 Mapper（归属 TaskRunLogService）。
 *
 * @author recall
 */
@Mapper
public interface TaskRunLogMapper extends BaseMapper<TaskRunLog> {
}
