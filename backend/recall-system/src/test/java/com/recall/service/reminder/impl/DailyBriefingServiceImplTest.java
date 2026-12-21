package com.recall.service.reminder.impl;

import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.entity.daily.DailyReport;
import com.recall.service.category.CategoryService;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.daily.DailyReportService;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.oa.OaSyncService;
import com.recall.service.requirement.RequirementDocumentService;
import com.recall.service.todo.TodoService;
import com.recall.vo.oa.OaMeetingVO;
import com.recall.vo.requirement.RequirementDocumentVO;
import com.recall.vo.todo.TodoVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 每日简报内容测试。
 * <p>
 * 重点：三个板块（今天收集的文档 / 今天的会议 / 今天优先做的事）齐全，待办按优先级排序，
 * 会议自动生成的待办不重复列，今天没有任何内容时返回 null（不推送）。
 *
 * @author recall
 */
class DailyBriefingServiceImplTest {

    private final RequirementDocumentService documentService = mock(RequirementDocumentService.class);
    private final OaMeetingService meetingService = mock(OaMeetingService.class);
    private final TodoService todoService = mock(TodoService.class);
    private final OaSyncService oaSyncService = mock(OaSyncService.class);
    private final DailyReportService dailyReportService = mock(DailyReportService.class);
    private final CategoryService categoryService = mock(CategoryService.class);
    private final com.recall.service.llm.LlmService llmService = mock(com.recall.service.llm.LlmService.class);
    private final DailyAttendanceService attendanceService = mock(DailyAttendanceService.class);

    private static final long COMPANY_CATEGORY_ID = 612L;
    private static final long STUDY_CATEGORY_ID = 627L;

    private final DailyBriefingServiceImpl briefingService = new DailyBriefingServiceImpl(
            documentService, meetingService, todoService, oaSyncService, dailyReportService, categoryService,
            llmService, attendanceService);

    @BeforeEach
    void setUp() {
        when(dailyReportService.listByDateRange(anyLong(), any(), any()))
                .thenReturn(List.of(new DailyReport())); // 默认当作「日报已写」，避免 18 点后多出提醒
        when(oaSyncService.getStatus(anyLong(), any())).thenReturn(null);
        when(categoryService.listCategoryTreeIds(anyLong(), org.mockito.ArgumentMatchers.eq("公司待办")))
                .thenReturn(List.of(COMPANY_CATEGORY_ID));
        when(categoryService.listCategoryTreeIds(anyLong(), org.mockito.ArgumentMatchers.eq("学习待办")))
                .thenReturn(List.of(STUDY_CATEGORY_ID));
    }

    @Test
    void buildMarkdown_llmAvailable_shouldUseLlmContent() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of(
                document("需求传递会议纪要", "https://doc.weixin.qq.com/doc/1")));
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        when(todoService.listTodayForUser(anyLong())).thenReturn(List.of());
        when(llmService.chat(anyString(), anyString())).thenReturn("## 今天手写风格\n- 只有模型组织的内容");

        String md = briefingService.buildMarkdown(1L);

        assertEquals("## 今天手写风格\n- 只有模型组织的内容", md, "有模型输出时不套固定模板");
    }

    @Test
    void buildMarkdown_llmFails_shouldFallbackToRules() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of(
                document("需求传递会议纪要", "https://doc.weixin.qq.com/doc/1")));
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        when(todoService.listTodayForUser(anyLong())).thenReturn(List.of());
        when(llmService.chat(anyString(), anyString())).thenThrow(new RuntimeException("网关不可用"));

        String md = briefingService.buildMarkdown(1L);

        assertTrue(md.contains("📄 今天收集到的文档（1）"), "模型失败回退规则文案");
    }

    @Test
    void buildMarkdown_attendanceAbnormal_shouldNotify() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of());
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        when(todoService.listTodayForUser(anyLong())).thenReturn(List.of());
        DailyAttendanceRecord abnormal = new DailyAttendanceRecord();
        abnormal.setWorkDate(LocalDate.now().minusDays(1));
        abnormal.setAttendanceResult("异常");
        abnormal.setAttendanceStatus("迟到6分钟");
        when(attendanceService.mapByDates(anyLong(), any())).thenReturn(Map.of(abnormal.getWorkDate(), abnormal));

        String md = briefingService.buildMarkdown(1L);

        assertTrue(md.contains("打卡异常"), "有异常考勤时晨报要提醒");
        assertTrue(md.contains("迟到6分钟"));
    }

    @Test
    void buildMarkdown_companyTodosExist_shouldOnlyListCompanyAndSortByPriority() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of(
                document("需求传递会议纪要", "https://doc.weixin.qq.com/doc/1")));
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of(
                meeting("需求传递会", LocalDateTime.now().plusHours(1))));
        long userId = 1L;
        when(todoService.listTodayForUser(userId)).thenReturn(List.of(
                todo("公司待办-中优先", "medium", COMPANY_CATEGORY_ID, true),
                todo("公司待办-高优先", "high", COMPANY_CATEGORY_ID, false),
                // 学习待办优先级再高也不列，公司待办优先
                todo("学习待办-高优先", "high", STUDY_CATEGORY_ID, false),
                // 与会议同名的自动待办：不应在待办区重复出现
                todo("需求传递会", "medium", COMPANY_CATEGORY_ID, false)));

        String md = briefingService.buildMarkdown(userId);

        assertTrue(md.contains("📄 今天收集到的文档（1）"));
        assertTrue(md.contains("[需求传递会议纪要](https://doc.weixin.qq.com/doc/1)"));
        assertTrue(md.contains("📅 今天的会议（1）"));
        assertTrue(md.contains("✅ 今天优先做（1）"), "只列最高优先级那一档（公司待办里的高优先级）");
        assertTrue(md.contains("【高】公司待办-高优先"));
        assertTrue(!md.contains("公司待办-中优先"), "有高优先级时不再列中优先级");
        assertTrue(!md.contains("学习待办-高优先"), "有公司待办时不列学习待办");
    }

    @Test
    void buildMarkdown_noHigh_shouldListMediumCompanyTodos() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of());
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        long userId = 1L;
        when(todoService.listTodayForUser(userId)).thenReturn(List.of(
                todo("公司待办-中优先", "medium", COMPANY_CATEGORY_ID, false),
                todo("公司待办-低优先", "low", COMPANY_CATEGORY_ID, false)));

        String md = briefingService.buildMarkdown(userId);

        assertTrue(md.contains("【中】公司待办-中优先"));
        assertTrue(!md.contains("公司待办-低优先"), "有中优先级时不列低优先级");
    }

    @Test
    void buildMarkdown_noCompanyTodos_shouldFallBackToStudy() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of());
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        long userId = 1L;
        when(todoService.listTodayForUser(userId)).thenReturn(List.of(
                todo("学习待办-高优先", "high", STUDY_CATEGORY_ID, false),
                todo("家庭待办的事", "high", 628L, false)));

        String md = briefingService.buildMarkdown(userId);

        assertTrue(md.contains("✅ 今天优先做（1）"));
        assertTrue(md.contains("学习待办-高优先"));
        assertTrue(!md.contains("家庭待办的事"), "只支持公司待办/学习待办两类");
    }

    @Test
    void buildEveningMarkdown_shouldListAttendedCancelledAndCompleted() {
        LocalDateTime now = LocalDateTime.now();
        OaMeetingVO attended = meeting("已参加的会", now.minusHours(2));
        OaMeetingVO cancelled = meeting("被取消的会", now.plusHours(1));
        cancelled.setStatus(1);
        OaMeetingVO upcoming = meeting("还没开的会", now.plusHours(3));
        when(meetingService.listAllByStartDate(anyLong(), any())).thenReturn(List.of(attended, cancelled, upcoming));
        when(todoService.listCompletedOnForCategories(anyLong(), any(), any())).thenReturn(List.of(
                todo("完成的公司待办", "high", COMPANY_CATEGORY_ID, false)));

        String md = briefingService.buildEveningMarkdown(1L);

        assertTrue(md.contains("今天回顾"));
        assertTrue(md.contains("已参加的会议（1）"));
        assertTrue(md.contains("已参加的会"));
        assertTrue(md.contains("已取消的会议（1）"));
        assertTrue(md.contains("被取消的会"));
        assertTrue(md.contains("已完成的待办（1）"));
        assertTrue(md.contains("完成的公司待办"));
        assertTrue(!md.contains("还没开的会"), "还没开的不算已参加");
    }

    @Test
    void buildEveningMarkdown_nothingToday_shouldReturnNull() {
        when(meetingService.listAllByStartDate(anyLong(), any())).thenReturn(List.of());
        when(todoService.listCompletedOnForCategories(anyLong(), any(), any())).thenReturn(List.of());

        assertNull(briefingService.buildEveningMarkdown(1L));
    }

    @Test
    void buildMarkdown_nothingToday_shouldReturnNull() {
        when(documentService.listMinutesCollectedOn(anyLong(), any())).thenReturn(List.of());
        when(meetingService.listByStartDate(anyLong(), any())).thenReturn(List.of());
        when(todoService.listTodayForUser(anyLong())).thenReturn(List.of());

        assertNull(briefingService.buildMarkdown(1L));
    }

    // ===================== 辅助 =====================

    private static RequirementDocumentVO document(String title, String url) {
        return RequirementDocumentVO.builder().title(title).url(url).build();
    }

    private static OaMeetingVO meeting(String title, LocalDateTime start) {
        OaMeetingVO vo = new OaMeetingVO();
        vo.setTitle(title);
        vo.setStartTime(start);
        vo.setEndTime(start.plusHours(1));
        vo.setLocation("24-404小会议");
        return vo;
    }

    private static TodoVO todo(String title, String priority, long categoryId, boolean overdue) {
        LocalDate day = overdue ? LocalDate.now().minusDays(2) : LocalDate.now();
        return TodoVO.builder()
                .title(title)
                .priority(priority)
                .categoryId(categoryId)
                .status("0")
                .createdAt(day.atTime(9, 0))
                .build();
    }
}
