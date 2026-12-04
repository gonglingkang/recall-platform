package com.recall.controller.oa;

import com.recall.common.api.Result;
import com.recall.common.context.UserContextHolder;
import com.recall.enums.OaSyncTriggerType;
import com.recall.service.oa.OaAttendanceSyncService;
import com.recall.service.oa.OaSyncService;
import com.recall.vo.oa.OaSyncLogVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * OA 同步 Controller。
 * <p>
 * 同步以周为单位（与 OA 工时表单一致）；date 传该周任一日期，
 * 后端按平台周（周一为起始）归一。同步为异步执行，前端轮询 status。
 *
 * @author recall
 */
@Tag(name = "OA 同步", description = "日报同步到 OA 工时日填报：触发(手动)、状态轮询、日志")
@RestController
@RequestMapping("/api/oa-sync")
@RequiredArgsConstructor
public class OaSyncController {

    private final OaSyncService oaSyncService;
    private final OaAttendanceSyncService oaAttendanceSyncService;
    private final com.recall.service.oa.OaPerformanceInterviewService oaPerformanceInterviewService;

    @Operation(summary = "手动触发同步", description = "异步执行（约1-3分钟），同周进行中返回 4802；只暂存待办不提交")
    @PostMapping("/weeks/{date}/trigger")
    public Result<OaSyncLogVO> trigger(@Parameter(description = "该周任一日期 YYYY-MM-DD")
                                       @PathVariable @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate date) {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaSyncService.startSync(userId, date, OaSyncTriggerType.MANUAL, null, null));
    }

    @Operation(summary = "查询某周同步状态", description = "返回该周最新一条同步日志；从未同步返回 data=null")
    @GetMapping("/weeks/{date}/status")
    public Result<OaSyncLogVO> status(@Parameter(description = "该周任一日期 YYYY-MM-DD")
                                      @PathVariable @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate date) {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaSyncService.getStatus(userId, date));
    }

    @Operation(summary = "标记该周已在OA提交", description = "用户在 OA 提交周报后手动告知平台（OA 无回调无法自动感知）：写入 oaSubmitted 标记，此后该周不再提供同步；仅限本周/上周，幂等")
    @PostMapping("/weeks/{date}/mark-submitted")
    public Result<OaSyncLogVO> markSubmitted(@Parameter(description = "该周任一日期 YYYY-MM-DD")
                                             @PathVariable @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate date) {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaSyncService.markSubmitted(userId, date));
    }

    @Operation(summary = "最近同步日志", description = "按开始时间倒序，默认10条")
    @GetMapping("/logs")
    public Result<List<OaSyncLogVO>> logs(@Parameter(description = "条数")
                                          @RequestParam(defaultValue = "10") int limit) {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaSyncService.listLogs(userId, limit));
    }

    @Operation(summary = "手动检查并填写绩效面谈", description = "登录 OA 查找门户待办里的绩效面谈，生成内容后只暂存待办（不提交），并企微通知；没有待办时返回 found=false")
    @PostMapping("/performance-interview/trigger")
    public Result<com.recall.service.oa.browser.OaPerformanceReviewClient.FillResult> triggerPerformanceInterview() {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaPerformanceInterviewService.scanAndFillByUserId(userId));
    }

    @Operation(summary = "探测绩效面谈表单", description = "登录 OA 打开门户待办里的绩效面谈，抓取字段结构与页面快照（只读，不填写不暂存）")
    @PostMapping("/performance-interview/discover")
    public Result<com.recall.service.oa.browser.OaPerformanceReviewClient.DiscoverResult> discoverPerformanceInterview() {
        Long userId = UserContextHolder.requireUserId();
        return Result.ok(oaPerformanceInterviewService.discoverForUser(userId));
    }

    @Operation(summary = "手动触发考勤抓取", description = "补抓缺失的打卡记录、跟进请假并同步到 OA（每天08:00也会自动执行）；同步执行，人数多时耗时较长")
    @PostMapping("/attendance/trigger")
    public Result<Integer> triggerAttendance() {
        return Result.ok(oaAttendanceSyncService.syncAll());
    }

    @Operation(summary = "重新抓取指定日考勤", description = "强制从 OA 重抓该日打卡记录并覆盖平台已有数据；用于 OA 修正考勤后刷新平台侧（日报页异常考勤的重新获取按钮）")
    @PostMapping("/attendance/{date}/refetch")
    public Result<Void> refetchAttendance(@Parameter(description = "日期 YYYY-MM-DD")
                                          @PathVariable @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate date) {
        Long userId = UserContextHolder.requireUserId();
        oaAttendanceSyncService.refetchDay(userId, date);
        return Result.ok();
    }
}
