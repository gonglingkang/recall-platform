package com.recall.dto.systemtask;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 系统任务开关请求。
 *
 * @author recall
 */
@Data
@Schema(description = "系统任务开关请求")
public class SystemTaskEnabledReq {

    @Schema(description = "是否启用")
    @NotNull(message = "开关状态不能为空")
    private Boolean enabled;
}
