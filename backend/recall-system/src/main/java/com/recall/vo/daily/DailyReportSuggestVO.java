package com.recall.vo.daily;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 日报自动带入建议（当天完成的公司待办）。
 *
 * @author recall
 */
@Data
@Builder
@Schema(description = "日报自动带入建议")
public class DailyReportSuggestVO {

    @Schema(description = "待办ID")
    private Long todoId;

    @Schema(description = "工作内容（取待办标题）")
    private String content;

    @Schema(description = "进度百分比（已完成固定 100）")
    private Integer progress;

    @Schema(description = "待办优先级 high/medium/low")
    private String priority;

    @Schema(description = "完成时间")
    private LocalDateTime doneAt;
}
