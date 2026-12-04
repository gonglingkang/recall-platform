package com.recall.service.reminder;

/**
 * 今日提醒推送 Service（企业微信群机器人）。
 * <p>
 * 把「今天要做什么」拼成 markdown 推到企微群；webhook 未配置时直接跳过，不影响平台内提醒。
 *
 * @author recall
 */
public interface ReminderPushService {

    /**
     * 推送指定用户今天的提醒到企微群。
     *
     * @param userId 用户
     * @return true=已推送；false=未配置 webhook 或今天没有提醒
     */
    boolean pushToday(Long userId);
}
