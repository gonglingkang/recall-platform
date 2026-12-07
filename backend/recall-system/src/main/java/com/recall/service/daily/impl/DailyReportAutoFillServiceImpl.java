package com.recall.service.daily.impl;

import com.recall.dto.daily.DailyReportItemReq;
import com.recall.dto.daily.DailyReportSaveReq;
import com.recall.dto.daily.DailyRewriteReq;
import com.recall.entity.daily.DailyReport;
import com.recall.entity.daily.DailyReportItem;
import com.recall.service.category.CategoryService;
import com.recall.service.daily.DailyForbiddenWords;
import com.recall.service.daily.DailyReportAutoFillService;
import com.recall.service.daily.DailyReportItemService;
import com.recall.service.daily.DailyReportItemTodoService;
import com.recall.service.daily.DailyReportService;
import com.recall.service.daily.DailyRewriteService;
import com.recall.service.todo.TodoService;
import com.recall.vo.todo.TodoVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 日报自动填写实现。
 * <p>
 * 只处理「公司待办」分类（含子分类）当天完成的待办；只追加不覆盖已有日报项；
 * 已关联进当天日报的待办不重复添加。禁用词处理：先 AI 改写，失败则跳过并记日志。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyReportAutoFillServiceImpl implements DailyReportAutoFillService {

    private static final String COMPANY_CATEGORY = "公司待办";

    private final DailyReportService dailyReportService;
    private final DailyReportItemService dailyReportItemService;
    private final DailyReportItemTodoService dailyReportItemTodoService;
    private final TodoService todoService;
    private final CategoryService categoryService;
    private final DailyForbiddenWords forbiddenWords;
    private final DailyRewriteService dailyRewriteService;

    @Override
    public boolean autoFillToday(Long userId) {
        return autoFillDate(userId, LocalDate.now());
    }

    @Override
    public boolean autoFillDate(Long userId, LocalDate date) {
        List<Long> companyCategoryIds = categoryService.listCategoryTreeIds(userId, COMPANY_CATEGORY);
        List<TodoVO> completed = todoService.listCompletedOnForCategories(userId, date, companyCategoryIds);
        if (completed.isEmpty()) {
            return false;
        }

        List<DailyReport> reports = dailyReportService.listByDateRange(userId, date, date);
        DailyReport report = reports.isEmpty() ? null : reports.get(0);

        List<DailyReportItemReq> items = new ArrayList<>();
        Set<Long> linkedTodoIds = new HashSet<>();
        if (report != null) {
            List<DailyReportItem> existing = dailyReportItemService.listByReportId(report.getId());
            Map<Long, List<Long>> todoIdsByItem = existing.isEmpty()
                    ? Map.of()
                    : dailyReportItemTodoService.listTodoIdsByItemIds(
                            existing.stream().map(DailyReportItem::getId).toList());
            for (DailyReportItem item : existing) {
                List<Long> todoIds = todoIdsByItem.getOrDefault(item.getId(), List.of());
                linkedTodoIds.addAll(todoIds);
                DailyReportItemReq req = new DailyReportItemReq();
                req.setContent(item.getContent());
                req.setProgress(item.getProgress() == null ? 0 : item.getProgress());
                req.setTodoIds(todoIds.isEmpty() ? null : todoIds);
                items.add(req);
            }
        }

        int added = 0;
        for (TodoVO todo : completed) {
            if (todo.getId() == null || linkedTodoIds.contains(todo.getId())) {
                continue;
            }
            String content = prepareContent(todo);
            if (content == null) {
                continue;
            }
            DailyReportItemReq req = new DailyReportItemReq();
            req.setContent(content);
            req.setProgress(100);
            req.setTodoIds(List.of(todo.getId()));
            items.add(req);
            added++;
        }
        if (added == 0) {
            return false;
        }

        DailyReportSaveReq saveReq = new DailyReportSaveReq();
        saveReq.setItems(items);
        dailyReportService.saveForUser(userId, date, saveReq);
        log.info("日报自动填写完成: userId={}, date={}, added={}", userId, date, added);
        return true;
    }

    /**
     * 生成可写入日报的内容：标题含禁用词时先 AI 改写，仍不合规就跳过。
     *
     * @return 可写入的内容；无法合规化时返回 null
     */
    private String prepareContent(TodoVO todo) {
        String title = todo.getTitle();
        if (forbiddenWords.findHits(title).isEmpty()) {
            return title;
        }
        try {
            DailyRewriteReq req = new DailyRewriteReq();
            req.setContent(title);
            req.setTodoTitle(title);
            req.setTodoNote(todo.getNote());
            String rewritten = dailyRewriteService.rewrite(req);
            if (rewritten != null && !rewritten.isBlank()
                    && forbiddenWords.findHits(rewritten).isEmpty()) {
                return rewritten.trim();
            }
        } catch (Exception e) {
            log.warn("日报自动填写：禁用词改写失败，跳过该待办: todoId={}, err={}", todo.getId(), e.getMessage());
        }
        log.warn("日报自动填写：待办标题含禁用词且无法改写，跳过: todoId={}", todo.getId());
        return null;
    }
}
