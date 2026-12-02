package com.recall.dto.requirement;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 会议纪要关联会议请求（手动绑定兜底）。
 *
 * @author recall
 */
@Data
@Schema(description = "会议纪要关联会议请求")
public class MeetingMinutesBindMeetingReq {

    @Schema(description = "会议ID")
    @NotNull(message = "会议不能为空")
    private Long meetingId;
}
