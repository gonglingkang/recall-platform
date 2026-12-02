package com.recall.vo.oa;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * OA 待开会议视图。
 *
 * @author recall
 */
@Data
@Schema(description = "OA 待开会议")
public class OaMeetingVO {

    @Schema(description = "会议ID")
    private Long id;

    @Schema(description = "会议主题")
    private String title;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Schema(description = "会议地点")
    private String location;

    @Schema(description = "发起人")
    private String organizer;

    @Schema(description = "主持人")
    private String host;

    @Schema(description = "记录人")
    private String recorder;

    @Schema(description = "与会人员(换行分隔)")
    private String attendees;

    @Schema(description = "会议状态: 0正常 1已取消")
    private Integer status;

    @Schema(description = "会议状态名称")
    private String statusName;

    @Schema(description = "会议当天自动生成的待办ID(为空表示未生成)")
    private Long todoId;

    @Schema(description = "会议分类")
    private String category;

    @Schema(description = "会议正文摘要")
    private String content;

    @Schema(description = "正文中的外部文档链接")
    private String docUrl;

    @Schema(description = "OA详情页链接")
    private String oaUrl;

    @Schema(description = "是否已结束")
    private Boolean finished;
}
