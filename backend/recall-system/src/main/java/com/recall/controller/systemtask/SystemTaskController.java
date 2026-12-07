package com.recall.controller.systemtask;

import com.recall.common.api.Result;
import com.recall.dto.systemtask.SystemTaskEnabledReq;
import com.recall.service.systemtask.SystemTaskService;
import com.recall.vo.systemtask.SystemTaskVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 系统任务 Controller。
 * <p>
 * 「定时任务」页的系统任务分区：查看内置定时任务的状态、上次执行，支持开关与立即执行。
 *
 * @author recall
 */
@Tag(name = "系统任务", description = "内置定时任务：列表、开关、立即执行")
@RestController
@RequestMapping("/api/system-tasks")
@RequiredArgsConstructor
public class SystemTaskController {

    private final SystemTaskService systemTaskService;

    @Operation(summary = "系统任务列表", description = "返回全部内置定时任务的定义、开关状态与上次执行结果")
    @GetMapping
    public Result<List<SystemTaskVO>> list() {
        return Result.ok(systemTaskService.list());
    }

    @Operation(summary = "设置任务开关", description = "停用后自动执行会跳过；手动执行不受影响")
    @PutMapping("/{key}/enabled")
    public Result<Void> setEnabled(@Parameter(description = "任务标识") @PathVariable String key,
                                   @Valid @RequestBody SystemTaskEnabledReq req) {
        systemTaskService.setEnabled(key, req.getEnabled());
        return Result.ok();
    }

    @Operation(summary = "查看消息格式示例", description = "企微推送类任务返回大概的 markdown 格式示例（含占位符，不是固定模板）；其他任务返回 null")
    @GetMapping("/{key}/format")
    public Result<String> format(@Parameter(description = "任务标识") @PathVariable String key) {
        return Result.ok(systemTaskService.formatExample(key));
    }

    @Operation(summary = "立即执行任务", description = "同步执行（部分任务如 OA 抓取需要 1-3 分钟），结果写入执行记录；日报自动填写可传 date 补填指定日期")
    @PostMapping("/{key}/run")
    public Result<SystemTaskVO> run(@Parameter(description = "任务标识") @PathVariable String key,
                                    @Parameter(description = "指定日期 YYYY-MM-DD（可选，目前仅日报自动填写使用）")
                                    @RequestParam(required = false)
                                    @org.springframework.format.annotation.DateTimeFormat(pattern = "yyyy-MM-dd")
                                    java.time.LocalDate date) {
        return Result.ok(systemTaskService.run(key, date));
    }
}
