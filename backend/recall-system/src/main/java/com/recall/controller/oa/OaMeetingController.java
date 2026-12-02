package com.recall.controller.oa;

import com.recall.common.api.Result;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.oa.OaMeetingSyncService;
import com.recall.vo.oa.OaMeetingVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * OA 待开会议 Controller。
 * <p>
 * 数据来自 OA 门户「待办工作」里的会议，每天 08:10 自动抓取，页面可手动刷新。
 * 刷新为同步执行（逐条打开详情，约 10 秒/条），期间持有 OA 用户锁，与工时同步互斥。
 *
 * @author recall
 */
@Tag(name = "OA 待开会议", description = "从 OA 门户待办抓取待开会议：列表、手动刷新、删除")
@RestController
@RequestMapping("/api/oa-meetings")
@RequiredArgsConstructor
public class OaMeetingController {

    private final OaMeetingService oaMeetingService;
    private final OaMeetingSyncService oaMeetingSyncService;

    @Operation(summary = "待开会议列表", description = "开始时间升序；默认只返回未结束的会议")
    @GetMapping
    public Result<List<OaMeetingVO>> list(@Parameter(description = "是否包含已结束的会议")
                                          @RequestParam(defaultValue = "false") boolean includeFinished) {
        return Result.ok(oaMeetingService.list(includeFinished));
    }

    @Operation(summary = "从OA刷新", description = "登录 OA 抓取门户待办里的会议（同步执行，会议多时耗时较长）；OA 正在同步工时时返回 4802")
    @PostMapping("/sync")
    public Result<Integer> sync() {
        return Result.ok(oaMeetingSyncService.syncCurrentUser());
    }

    @Operation(summary = "手动取消会议", description = "会议临时取消时立即标记为已取消（不必等 OA 同步）；标记后不会被后续同步重置")
    @PutMapping("/{id}/cancel")
    public Result<Void> cancel(@Parameter(description = "会议ID") @PathVariable Long id) {
        oaMeetingService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除会议", description = "误同步时清理，不影响 OA")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@Parameter(description = "会议ID") @PathVariable Long id) {
        oaMeetingService.delete(id);
        return Result.ok();
    }
}
