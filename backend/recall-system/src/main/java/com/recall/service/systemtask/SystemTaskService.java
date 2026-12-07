package com.recall.service.systemtask;

import com.recall.enums.SystemTaskKey;
import com.recall.vo.systemtask.SystemTaskVO;

import java.util.List;

/**
 * 系统任务 Service：列表、开关、手动执行。
 * <p>
 * 任务定义在 {@link SystemTaskKey}；开关与执行记录分别由对应的 Service 管理。
 *
 * @author recall
 */
public interface SystemTaskService {

    /**
     * 当前用户的系统任务列表（含开关与上次执行）。
     *
     * @return 任务视图
     */
    List<SystemTaskVO> list();

    /**
     * 设置任务开关（当前用户）。
     *
     * @param key     任务标识
     * @param enabled 是否启用
     */
    void setEnabled(String key, boolean enabled);

    /**
     * 手动执行任务（当前用户，不受开关限制），并记录执行结果。
     *
     * @param key 任务标识
     * @return 执行后的任务视图（含最新结果）
     */
    SystemTaskVO run(String key);

    /**
     * 手动执行任务（可指定日期，目前仅日报自动填写使用）。
     *
     * @param key  任务标识
     * @param date 指定日期（null=按任务默认，如今天）
     * @return 执行后的任务视图
     */
    SystemTaskVO run(String key, java.time.LocalDate date);

    /**
     * 任务消息格式示例（仅企微推送类任务有），用于页面预览格式、判断是否需要调整。
     * <p>只是大概的结构示例，不是固定模板；实际内容由生成逻辑产出。
     *
     * @param key 任务标识
     * @return markdown 格式示例；该任务没有消息格式返回 null
     */
    String formatExample(String key);
}
