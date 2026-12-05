package com.recall.vo.systemtask;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统任务视图（定义 + 开关 + 上次执行）。
 *
 * @author recall
 */
@Data
@Schema(description = "系统任务")
public class SystemTaskVO {

    @Schema(description = "任务标识")
    private String key;

    @Schema(description = "任务分类: OA/企微/系统")
    private String category;

    @Schema(description = "任务分类展示名")
    private String categoryTitle;

    @Schema(description = "任务名称")
    private String title;

    @Schema(description = "任务说明")
    private String description;

    @Schema(description = "计划时间说明")
    private String schedule;

    @Schema(description = "是否启用")
    private Boolean enabled;

    @Schema(description = "上次执行开始时间")
    private LocalDateTime lastRunAt;

    @Schema(description = "上次执行状态: 1运行中 2成功 3失败")
    private Integer lastStatus;

    @Schema(description = "上次执行结果摘要/失败原因")
    private String lastMessage;
}
