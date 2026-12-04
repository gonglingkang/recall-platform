package com.recall.service.daily;

import com.recall.BaseTest;
import com.recall.dto.daily.DailyReportItemReq;
import com.recall.dto.daily.DailyReportSaveReq;
import com.recall.dto.todo.TodoCreateReq;
import com.recall.dto.todo.TodoStatusReq;
import com.recall.enums.TodoStatus;
import com.recall.service.todo.TodoService;
import com.recall.vo.daily.DailyReportSuggestVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 日报自动带入建议测试。
 * <p>
 * 重点：只带「公司待办」当天完成的；其他分类不带；已关联进日报的不重复带。
 *
 * @author recall
 */
@Transactional
class DailyReportSuggestTest extends BaseTest {

    private static final LocalDate TODAY = LocalDate.now();

    @Autowired
    private DailyReportService dailyReportService;
    @Autowired
    private TodoService todoService;

    @Test
    void suggestions_shouldOnlyIncludeCompletedCompanyTodosOfToday() {
        Long userId = loginAsNewUser();
        Long companyId = createCategory(userId, "公司待办");
        Long familyId = createCategory(userId, "家庭待办");
        Long doneId = createAndComplete("公司待办-已完成", companyId);
        createAndComplete("家庭待办-已完成", familyId);
        // 公司待办但未完成：不带
        TodoCreateReq pending = new TodoCreateReq();
        pending.setTitle("公司待办-未完成");
        pending.setCategoryId(companyId);
        todoService.create(pending);

        List<DailyReportSuggestVO> suggestions = dailyReportService.suggestions(TODAY);

        assertEquals(1, suggestions.size());
        assertEquals(doneId, suggestions.get(0).getTodoId());
        assertEquals("公司待办-已完成", suggestions.get(0).getContent());
        assertEquals(100, suggestions.get(0).getProgress());
    }

    @Test
    void suggestions_linkedTodoInReport_shouldNotSuggestAgain() {
        Long userId = loginAsNewUser();
        Long companyId = createCategory(userId, "公司待办");
        Long todoId = createAndComplete("公司待办-已关联", companyId);

        DailyReportItemReq item = new DailyReportItemReq();
        item.setContent("公司待办-已关联，进度100%");
        item.setProgress(100);
        item.setTodoIds(List.of(todoId));
        DailyReportSaveReq req = new DailyReportSaveReq();
        req.setItems(List.of(item));
        dailyReportService.save(TODAY, req);

        assertTrue(dailyReportService.suggestions(TODAY).isEmpty(), "已关联进日报的待办不再建议");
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
