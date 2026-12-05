package com.recall.service.reminder;

import com.recall.enums.SystemTaskKey;
import com.recall.service.holiday.HolidayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * 今日简报定时推送（企业微信群机器人 / 智能机器人）。
 * <p>
 * 早间 08:15 推当天安排；晚间推当天回顾：
 * 普通工作日 18:00，周二/周三改为 21:00（用户要求）；休息日不推。
 *
 * @author recall
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReminderPushJob {

    private final ReminderPushService reminderPushService;
    private final HolidayService holidayService;
    private final com.recall.service.systemtask.SystemTaskLogSupport logSupport;

    @Value("${recall.reminder.owner-user-id:140}")
    private Long ownerUserId;

    @Scheduled(cron = "${recall.reminder.morning-cron:0 15 8 * * ?}", zone = "Asia/Shanghai")
    public void pushMorning() {
        // 早间简报只在工作日发（周末/法定节假日跳过，补班日按工作日）
        if (skipToday()) {
            return;
        }
        logSupport.runAuto(SystemTaskKey.REMINDER_MORNING, ownerUserId, () -> {
            boolean pushed = reminderPushService.pushToday(ownerUserId);
            return pushed ? "已推送早间简报" : "无内容或推送通道未配置";
        });
    }

    /** 晚间回顾 18:00（周二/周三不在这里跑） */
    @Scheduled(cron = "${recall.reminder.evening-cron:0 0 18 * * ?}", zone = "Asia/Shanghai")
    public void pushEvening() {
        if (skipToday() || isTuesdayOrWednesday()) {
            return;
        }
        pushEveningNow("18:00");
    }

    /** 周二/周三晚间回顾 21:00 */
    @Scheduled(cron = "${recall.reminder.evening-late-cron:0 0 21 * * ?}", zone = "Asia/Shanghai")
    public void pushEveningLate() {
        if (skipToday() || !isTuesdayOrWednesday()) {
            return;
        }
        pushEveningNow("21:00");
    }

    private void pushEveningNow(String slot) {
        logSupport.runAuto(SystemTaskKey.REMINDER_EVENING, ownerUserId, () -> {
            boolean pushed = reminderPushService.pushEvening(ownerUserId);
            return (pushed ? "已推送晚间回顾" : "无内容或推送通道未配置") + "（" + slot + "）";
        });
    }

    /** 休息日不推晚间回顾（周末/法定节假日；补班日按工作日处理） */
    private boolean skipToday() {
        return holidayService.isRestDay(LocalDate.now());
    }

    private static boolean isTuesdayOrWednesday() {
        DayOfWeek day = LocalDate.now().getDayOfWeek();
        return day == DayOfWeek.TUESDAY || day == DayOfWeek.WEDNESDAY;
    }
}
