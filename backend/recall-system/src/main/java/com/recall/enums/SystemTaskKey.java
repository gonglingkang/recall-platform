package com.recall.enums;

import lombok.Getter;

/**
 * 系统内置定时任务。
 * <p>
 * 「定时任务」页的系统任务分区展示；开关存 system_task_states，执行记录存 task_run_logs。
 *
 * @author recall
 */
@Getter
public enum SystemTaskKey {

    /** OA 考勤抓取（含请假补录） */
    OA_ATTENDANCE(SystemTaskCategory.OA, "OA 考勤抓取", "补抓近期缺失的打卡记录，补录其中的请假", "工作日 08:00"),
    /** OA 待开会议同步 */
    OA_MEETINGS(SystemTaskCategory.OA, "OA 待开会议同步", "从门户待办同步会议，生成当天待办", "工作日 08:10"),
    /** 企微早间简报 */
    REMINDER_MORNING(SystemTaskCategory.WECOM, "企微早间简报", "工作日推送今天的文档、会议与优先待办", "工作日 08:15"),
    /** 绩效面谈检查 */
    PERFORMANCE_INTERVIEW(SystemTaskCategory.OA, "绩效面谈检查", "检查 OA 是否有绩效面谈，自动填写并只暂存", "工作日 12:00"),
    /** 日报自动填写 */
    DAILY_AUTOFILL(SystemTaskCategory.SYSTEM, "日报自动填写", "把当天完成的公司待办补进日报", "工作日 17:50；周二/周三 20:50"),
    /** 企微晚间回顾 */
    REMINDER_EVENING(SystemTaskCategory.WECOM, "企微晚间回顾", "推送已参加/已取消会议与已完成待办", "工作日 18:00；周二/周三 21:00"),
    /** 定时待办生成 */
    TODO_TEMPLATE(SystemTaskCategory.SYSTEM, "定时待办生成", "按周期模板生成到期待办", "每分钟扫描");

    private final SystemTaskCategory category;
    private final String title;
    private final String description;
    private final String schedule;

    SystemTaskKey(SystemTaskCategory category, String title, String description, String schedule) {
        this.category = category;
        this.title = title;
        this.description = description;
        this.schedule = schedule;
    }

    /**
     * 按 key 反查；非法 key 返回 null。
     *
     * @param key 任务标识（枚举名）
     * @return 枚举；不存在返回 null
     */
    public static SystemTaskKey of(String key) {
        if (key == null) {
            return null;
        }
        for (SystemTaskKey k : values()) {
            if (k.name().equals(key)) {
                return k;
            }
        }
        return null;
    }
}
