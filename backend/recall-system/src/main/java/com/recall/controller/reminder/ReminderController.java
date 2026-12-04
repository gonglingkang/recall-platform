package com.recall.controller.reminder;

import com.recall.common.api.Result;
import com.recall.dto.reminder.ReminderStatusReq;
import com.recall.service.reminder.ReminderService;
import com.recall.vo.reminder.ReminderVO;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 今日提醒 Controller。
 * <p>
 * 「今天要做什么」由规则生成（会议/待办/OA 工时截止/日报未写/考勤异常），打开页面时按当前数据刷新；
 * 同一天同一件事只提醒一次，可标记已读或今日忽略。
 *
 * @author recall
 */
@Tag(name = "今日提醒", description = "今天要做什么：规则提醒的生成、查看与状态更新")
@RestController
@RequestMapping("/api/reminders")
@RequiredArgsConstructor
public class ReminderController {

    private final ReminderService reminderService;
    private final com.recall.service.reminder.ReminderPushService reminderPushService;

    @Operation(summary = "今日提醒", description = "按当前数据生成并返回今天的提醒（已忽略的不返回），紧急在前")
    @GetMapping("/today")
    public Result<List<ReminderVO>> today() {
        return Result.ok(reminderService.listToday());
    }

    @Operation(summary = "立即推送到企微", description = "把今天的提醒立刻发到企业微信群（用于验证 webhook 配置）；未配置 webhook 返回 false")
    @PostMapping("/push")
    public Result<Boolean> push() {
        Long userId = com.recall.common.context.UserContextHolder.requireUserId();
        return Result.ok(reminderPushService.pushToday(userId));
    }

    @Operation(summary = "更新提醒状态", description = "1已读 2今日忽略 3完成")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(@Parameter(description = "提醒ID") @PathVariable Long id,
                                     @Valid @RequestBody ReminderStatusReq req) {
        reminderService.updateStatus(id, req.getStatus());
        return Result.ok();
    }
}
