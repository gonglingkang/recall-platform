package com.recall.dto.reminder;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 提醒状态更新请求。
 *
 * @author recall
 */
@Data
@Schema(description = "提醒状态更新请求")
public class ReminderStatusReq {

    @Schema(description = "目标状态：1已读 2今日忽略 3完成")
    @NotNull(message = "状态不能为空")
    private Integer status;
}
