package com.recall.service.daily;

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
 * 日报定时自动填写。
 * <p>
 * 工作日 17:50 自动把当天完成的「公司待办」补进日报；周二/周三改为 20:50（用户要求）。
 * 休息日（周末/法定节假日，补班日除外）不执行。
 *
 * @author recall
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyReportAutoFillJob {

    private final DailyReportAutoFillService autoFillService;
    private final HolidayService holidayService;
    private final com.recall.service.systemtask.SystemTaskLogSupport logSupport;

    @Value("${recall.daily.auto-fill.enabled:true}")
    private boolean enabled;

    @Value("${recall.daily.auto-fill.owner-user-id:140}")
    private Long ownerUserId;

    /** 工作日 17:50（周二/周三不在这里跑） */
    @Scheduled(cron = "${recall.daily.auto-fill.cron:0 50 17 * * ?}", zone = "Asia/Shanghai")
    public void fillAfternoon() {
        if (!enabled || skipToday() || isTuesdayOrWednesday()) {
            return;
        }
        fill("17:50");
    }

    /** 周二/周三 20:50（用户要求：这两天默认晚些再填） */
    @Scheduled(cron = "${recall.daily.auto-fill.late-cron:0 50 20 * * ?}", zone = "Asia/Shanghai")
    public void fillLate() {
        if (!enabled || skipToday() || !isTuesdayOrWednesday()) {
            return;
        }
        fill("20:50");
    }

    private void fill(String slot) {
        logSupport.runAuto(SystemTaskKey.DAILY_AUTOFILL, ownerUserId, () -> {
            boolean filled = autoFillService.autoFillToday(ownerUserId);
            log.info("日报定时自动填写({}): userId={}, filled={}", slot, ownerUserId, filled);
            return (filled ? "已补充并保存日报" : "没有可补的内容") + "（" + slot + "）";
        });
    }

    /** 休息日不填（含法定节假日；补班日按工作日处理） */
    private boolean skipToday() {
        return holidayService.isRestDay(LocalDate.now());
    }

    private static boolean isTuesdayOrWednesday() {
        DayOfWeek day = LocalDate.now().getDayOfWeek();
        return day == DayOfWeek.TUESDAY || day == DayOfWeek.WEDNESDAY;
    }
}
