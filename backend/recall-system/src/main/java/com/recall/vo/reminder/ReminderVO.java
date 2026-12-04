package com.recall.vo.reminder;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 今日提醒视图。
 *
 * @author recall
 */
@Data
@Schema(description = "今日提醒")
public class ReminderVO {

    @Schema(description = "提醒ID")
    private Long id;

    @Schema(description = "类型: MEETING/TODO/OA_DEADLINE/DAILY_REPORT/ATTENDANCE")
    private String type;

    @Schema(description = "提醒标题")
    private String title;

    @Schema(description = "补充说明")
    private String detail;

    @Schema(description = "关联截止时间")
    private LocalDateTime dueAt;

    @Schema(description = "级别: 0提示 1普通 2紧急")
    private Integer level;

    @Schema(description = "状态: 0未读 1已读 2今日忽略 3完成")
    private Integer status;
}
