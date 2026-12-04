package com.recall.service.reminder;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 今日提醒定时推送（企业微信群机器人）。
 * <p>
 * 每天 08:15 推早间简报、18:00 推下班收尾；webhook 未配置时跳过。
 * 推送失败只记日志，不影响平台内提醒。
 *
 * @author recall
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReminderPushJob {

    private final ReminderPushService reminderPushService;

    @Value("${recall.reminder.owner-user-id:140}")
    private Long ownerUserId;

    @Scheduled(cron = "${recall.reminder.morning-cron:0 15 8 * * ?}", zone = "Asia/Shanghai")
    public void pushMorning() {
        push("早间");
    }

    @Scheduled(cron = "${recall.reminder.evening-cron:0 0 18 * * ?}", zone = "Asia/Shanghai")
    public void pushEvening() {
        push("下班");
    }

    private void push(String slot) {
        try {
            boolean pushed = reminderPushService.pushToday(ownerUserId);
            log.info("今日提醒{}推送: userId={}, pushed={}", slot, ownerUserId, pushed);
        } catch (Exception e) {
            log.warn("今日提醒{}推送异常: userId={}, err={}", slot, ownerUserId, e.getMessage());
        }
    }
}
