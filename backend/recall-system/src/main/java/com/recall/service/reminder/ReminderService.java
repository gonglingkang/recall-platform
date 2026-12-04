package com.recall.service.reminder;

import com.recall.vo.reminder.ReminderVO;

import java.util.List;

/**
 * 今日提醒 Service。
 * <p>
 * 「今天要做什么」由规则生成（会议、待办、OA 工时截止、日报未写、考勤异常），
 * 打开页面时按当前数据刷新；同一天同一来源只提醒一次，已读/忽略状态持久化。
 * 本 Service 是 ReminderMapper 的唯一归属方。
 *
 * @author recall
 */
public interface ReminderService {

    /**
     * 生成并返回当前用户今天的提醒（已忽略的不返回）。
     *
     * @return 提醒列表（紧急在前，截止时间近的在前）
     */
    List<ReminderVO> listToday();

    /**
     * 生成并返回指定用户今天的提醒（定时推送等无请求上下文场景）。
     *
     * @param userId 用户
     * @return 提醒列表
     */
    List<ReminderVO> listToday(Long userId);

    /**
     * 更新提醒状态（已读/今日忽略/完成）。
     *
     * @param id     提醒 ID
     * @param status 目标状态：1已读 2今日忽略 3完成
     */
    void updateStatus(Long id, int status);
}
