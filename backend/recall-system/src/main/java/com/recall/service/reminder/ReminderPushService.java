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

    /**
     * 推送指定用户今天的晚间回顾（已参加/已取消会议、已完成公司待办）。
     *
     * @param userId 用户
     * @return true=已推送；false=未配置或今天没有回顾内容
     */
    boolean pushEvening(Long userId);

    /**
     * 推送任意 markdown 消息到企微（绩效面谈结果等业务通知复用同一通道）。
     *
     * @param userId  用户
     * @param content markdown 内容
     * @return true=已推送；false=未配置通道
     */
    boolean pushMessage(Long userId, String content);
}
