package com.recall.service.reminder;

/**
 * 每日简报 Service。
 * <p>
 * 把「今天收集到的文档、今天的会议、今天优先做的事」拼成企微 markdown 简报，
 * 供定时推送和手动推送使用。没有任何内容时返回 null（当天不推送）。
 *
 * @author recall
 */
public interface DailyBriefingService {

    /**
     * 构建指定用户今天的简报 markdown。
     *
     * @param userId 用户
     * @return markdown 内容；今天没有任何值得推送的内容时返回 null
     */
    String buildMarkdown(Long userId);

    /**
     * 构建指定用户今天的晚间回顾（已参加/已取消的会议、已完成的公司待办）。
     *
     * @param userId 用户
     * @return markdown 内容；今天没有任何回顾内容时返回 null
     */
    String buildEveningMarkdown(Long userId);
}
