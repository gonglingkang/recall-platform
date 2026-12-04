package com.recall.dao.reminder;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.recall.entity.reminder.Reminder;
import org.apache.ibatis.annotations.Mapper;

/**
 * 今日提醒 Mapper（归属 ReminderService）。
 *
 * @author recall
 */
@Mapper
public interface ReminderMapper extends BaseMapper<Reminder> {
}
