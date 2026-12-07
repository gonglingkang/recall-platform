package com.recall.service.daily;

import com.recall.BaseTest;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.dto.daily.DailyReportItemReq;
import com.recall.dto.daily.DailyReportSaveReq;
import com.recall.dto.daily.DailyRewriteReq;
import com.recall.dto.todo.TodoCreateReq;
import com.recall.dto.todo.TodoStatusReq;
import com.recall.entity.daily.DailyReport;
import com.recall.enums.TodoStatus;
import com.recall.service.todo.TodoService;
import com.recall.vo.daily.DailyReportVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 日报定时自动填写测试。
 * <p>
 * 重点：只填当天完成的公司待办、已有日报只追加不覆盖、重复执行不重复、禁用词先 AI 改写、
 * 改写不成功则跳过。
 *
 * @author recall
 */
@Transactional
class DailyReportAutoFillServiceTest extends BaseTest {

    private static final LocalDate TODAY = LocalDate.now();

    @Autowired
    private DailyReportAutoFillService autoFillService;
    @Autowired
    private DailyReportService dailyReportService;
    @Autowired
    private DailyReportItemService dailyReportItemService;
    @Autowired
    private TodoService todoService;
    @MockBean
    private DailyRewriteService dailyRewriteService;

    @Test
    void autoFill_shouldAddCompletedCompanyTodosAndBeIdempotent() {
        Long userId = loginAsNewUser();
        Long company = createCategory(userId, "公司待办");
        Long family = createCategory(userId, "家庭待办");
        Long todoId = createAndComplete("公司待办-已完成", company);
        createAndComplete("家庭待办-已完成", family);

        assertTrue(autoFillService.autoFillToday(userId));

        DailyReportVO report = dailyReportService.getByDate(TODAY);
        assertEquals(1, report.getItems().size(), "只带公司待办，家庭待办不带");
        assertEquals("公司待办-已完成", report.getItems().get(0).getContent());
        assertEquals(100, report.getItems().get(0).getProgress());
        assertEquals(todoId, report.getItems().get(0).getTodos().get(0).getId());

        // 再跑一次：已关联的不重复添加
        assertFalse(autoFillService.autoFillToday(userId));
        assertEquals(1, dailyReportService.getByDate(TODAY).getItems().size());
    }

    @Test
    void autoFill_withoutLoginContext_shouldStillSave() {
        Long userId = loginAsNewUser();
        Long company = createCategory(userId, "公司待办");
        createAndComplete("定时线程-公司待办", company);

        // 模拟定时任务线程：没有登录上下文
        UserContextHolder.clear();

        assertTrue(autoFillService.autoFillToday(userId), "无登录上下文也应能保存日报");
        List<DailyReport> reports = dailyReportService.listByDateRange(userId, TODAY, TODAY);
        assertEquals(1, reports.size());
        assertEquals(1, dailyReportItemService.listByReportId(reports.get(0).getId()).size());
    }

    @Test
    void autoFill_existingReport_shouldAppendWithoutOverwriting() {
        Long userId = loginAsNewUser();
        Long company = createCategory(userId, "公司待办");
        createAndComplete("公司待办-已完成", company);

        // 用户先手写了一条日报
        DailyReportItemReq manual = new DailyReportItemReq();
        manual.setContent("手写的日报内容");
        manual.setProgress(80);
        DailyReportSaveReq saveReq = new DailyReportSaveReq();
        saveReq.setItems(List.of(manual));
        dailyReportService.save(TODAY, saveReq);

        assertTrue(autoFillService.autoFillToday(userId));

        DailyReportVO report = dailyReportService.getByDate(TODAY);
        assertEquals(2, report.getItems().size());
        assertEquals("手写的日报内容", report.getItems().get(0).getContent(), "手写内容保留在最前");
        assertEquals(80, report.getItems().get(0).getProgress());
        assertEquals("公司待办-已完成", report.getItems().get(1).getContent());
    }

    @Test
    void autoFill_forbiddenTitle_shouldUseAiRewrittenContent() {
        Long userId = loginAsNewUser();
        Long company = createCategory(userId, "公司待办");
        createAndComplete("服务日志优化", company);
        when(dailyRewriteService.rewrite(any(DailyRewriteReq.class))).thenReturn("服务日志检查");

        assertTrue(autoFillService.autoFillToday(userId));

        assertEquals("服务日志检查", dailyReportService.getByDate(TODAY).getItems().get(0).getContent());
    }

    @Test
    void autoFill_rewriteStillForbidden_shouldSkipThatTodo() {
        Long userId = loginAsNewUser();
        Long company = createCategory(userId, "公司待办");
        createAndComplete("服务日志优化", company);
        // 改写结果仍含禁用词 → 该条跳过，不写进日报
        when(dailyRewriteService.rewrite(any(DailyRewriteReq.class))).thenReturn("服务日志优化");
        // 或者改写失败
        when(dailyRewriteService.rewrite(any(DailyRewriteReq.class)))
                .thenThrow(new BusinessException(4902, "改写结果仍含禁用词"));

        assertFalse(autoFillService.autoFillToday(userId));
        assertTrue(dailyReportService.listByDateRange(userId, TODAY, TODAY).isEmpty());
    }

    // ===================== 辅助 =====================

    private Long createAndComplete(String title, Long categoryId) {
        TodoCreateReq req = new TodoCreateReq();
        req.setTitle(title);
        req.setCategoryId(categoryId);
        Long id = todoService.create(req).getId();
        TodoStatusReq done = new TodoStatusReq();
        done.setStatus(TodoStatus.DONE);
        todoService.changeStatus(id, done);
        return id;
    }
}
