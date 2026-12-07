package com.recall.service.daily;

/**
 * 日报自动填写 Service。
 * <p>
 * 把当天「公司待办」里已完成、还没写进当天日报的待办自动补进日报项。
 * 已有日报内容一律保留（只追加，不覆盖）；含公司禁用词的待办会先尝试 AI 合规改写，
 * 改写不成功则跳过该条，避免把违规内容写进日报。
 *
 * @author recall
 */
public interface DailyReportAutoFillService {

    /**
     * 自动填写指定用户今天的日报。
     *
     * @param userId 用户
     * @return true=本次有新增内容并已保存；false=没有可补的内容
     */
    boolean autoFillToday(Long userId);

    /**
     * 自动填写指定用户某天的日报（补填历史日期 / 定时任务用）。
     *
     * @param userId 用户
     * @param date   日期
     * @return true=有新增内容并已保存；false=没有可补的内容
     */
    boolean autoFillDate(Long userId, java.time.LocalDate date);
}
