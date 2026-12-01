package com.recall.service.oa;

import com.recall.entity.daily.DailyLeaveRecord;
import com.recall.entity.daily.DailyReport;
import com.recall.entity.daily.DailyReportItem;
import com.recall.entity.oa.OaUserConfig;
import com.recall.enums.LeavePeriod;
import com.recall.service.daily.DailyLeaveService;
import com.recall.service.daily.DailyReportItemService;
import com.recall.service.daily.DailyReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OA 工时填写计划构建测试。
 * <p>
 * 纯规划逻辑不访问库，依赖的 Service 直接 Mock（不起 Spring 上下文，不继承 BaseTest）。
 * 重点：请假行/工作行的拆分与占比（全天 1、上午假 0.47、下午假 0.53）、同步范围过滤与标注。
 *
 * @author recall
 */
class OaContentBuilderTest {

    private static final long USER_ID = 1L;
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 23);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final LocalDate WEDNESDAY = MONDAY.plusDays(2);
    private static final LocalDate THURSDAY = MONDAY.plusDays(3);
    private static final LocalDate FRIDAY = MONDAY.plusDays(4);
    private static final String DEV_PROJECT = "中台底座（三期）";
    private static final String LEAVE_PROJECT = "请假-产研中心中台事业群中台架构研发部";

    private final DailyReportService dailyReportService = mock(DailyReportService.class);
    private final DailyReportItemService dailyReportItemService = mock(DailyReportItemService.class);
    private final DailyLeaveService dailyLeaveService = mock(DailyLeaveService.class);
    private final OaContentBuilder builder =
            new OaContentBuilder(dailyReportService, dailyReportItemService, dailyLeaveService);

    private final List<DailyReport> reports = new ArrayList<>();
    private final Map<Long, List<DailyReportItem>> itemsByReport = new HashMap<>();
    private final List<DailyLeaveRecord> leaves = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // 与真实 Service 语义一致：日报按日期范围过滤、条目按日报 id 批量取、请假按日期集合过滤
        when(dailyReportService.listByDateRange(eq(USER_ID), any(), any())).thenAnswer(inv -> {
            LocalDate start = inv.getArgument(1);
            LocalDate end = inv.getArgument(2);
            return reports.stream()
                    .filter(r -> !r.getReportDate().isBefore(start) && !r.getReportDate().isAfter(end))
                    .toList();
        });
        when(dailyReportItemService.listByReportIds(anyList())).thenAnswer(inv -> {
            List<Long> reportIds = inv.getArgument(0);
            Map<Long, List<DailyReportItem>> result = new HashMap<>();
            reportIds.forEach(id -> result.put(id, itemsByReport.getOrDefault(id, List.of())));
            return result;
        });
        when(dailyLeaveService.mapByDates(eq(USER_ID), anyCollection())).thenAnswer(inv -> {
            Collection<LocalDate> dates = inv.getArgument(1);
            return leaves.stream().filter(l -> dates.contains(l.getLeaveDate()))
                    .collect(Collectors.toMap(DailyLeaveRecord::getLeaveDate, l -> l));
        });
    }

    // ===================== 请假行 / 工作行占比 =====================

    @Test
    void buildWeekPlan_fullDayLeave_singleLeaveRowRatioOne() {
        givenLeave(THURSDAY, LeavePeriod.FULL_DAY);
        // 全天请假即使当天留有日报，也只填 1 行请假项目，不再填工作行
        givenReport(1L, THURSDAY, "全天请假却留有日报");

        List<OaContentBuilder.FillRow> rows = rowsOf(build(null), THURSDAY);

        assertEquals(1, rows.size());
        assertRow(rows.get(0), LEAVE_PROJECT, true, "", 1.0);
    }

    @Test
    void buildWeekPlan_amLeaveWithReport_leaveRow047ThenWorkRow053() {
        givenLeave(TUESDAY, LeavePeriod.AM);
        givenReport(1L, TUESDAY, "接口联调", "梳理字段");

        List<OaContentBuilder.FillRow> rows = rowsOf(build(null), TUESDAY);

        assertEquals(2, rows.size());
        assertRow(rows.get(0), LEAVE_PROJECT, true, "", 0.47);
        assertRow(rows.get(1), DEV_PROJECT, false, "1、接口联调，进度100%\n2、梳理字段，进度100%", 0.53);
    }

    @Test
    void buildWeekPlan_pmLeaveWithReport_leaveRow053ThenWorkRow047() {
        givenLeave(WEDNESDAY, LeavePeriod.PM);
        givenReport(1L, WEDNESDAY, "发布脚本验证");

        List<OaContentBuilder.FillRow> rows = rowsOf(build(null), WEDNESDAY);

        assertEquals(2, rows.size());
        assertRow(rows.get(0), LEAVE_PROJECT, true, "", 0.53);
        assertRow(rows.get(1), DEV_PROJECT, false, "1、发布脚本验证，进度100%", 0.47);
    }

    @Test
    void buildWeekPlan_halfDayLeaveWithoutReport_onlyLeaveRow() {
        givenLeave(TUESDAY, LeavePeriod.AM);
        givenLeave(WEDNESDAY, LeavePeriod.PM);

        OaContentBuilder.WeekPlan plan = build(null);

        // 半天假但没写日报：只填请假行（合计不足 1），补写日报后重新同步会覆盖
        List<OaContentBuilder.FillRow> amRows = rowsOf(plan, TUESDAY);
        assertEquals(1, amRows.size());
        assertRow(amRows.get(0), LEAVE_PROJECT, true, "", 0.47);

        List<OaContentBuilder.FillRow> pmRows = rowsOf(plan, WEDNESDAY);
        assertEquals(1, pmRows.size());
        assertRow(pmRows.get(0), LEAVE_PROJECT, true, "", 0.53);
    }

    @Test
    void buildWeekPlan_noLeave_workRowRatioOne() {
        givenReport(1L, MONDAY, "需求澄清");

        List<OaContentBuilder.FillRow> rows = rowsOf(build(null), MONDAY);

        assertEquals(1, rows.size());
        assertRow(rows.get(0), DEV_PROJECT, false, "1、需求澄清，进度100%", 1.0);
    }

    @Test
    void buildWeekPlan_noReportNoLeave_dayNotInPlan() {
        givenReport(1L, MONDAY, "需求澄清");

        OaContentBuilder.WeekPlan plan = build(null);

        assertEquals(List.of(MONDAY), datesOf(plan));
    }

    // ===================== 请假快照（同步成功后据此标记「已写入 OA」） =====================

    @Test
    void buildWeekPlan_leaveSnapshot_shouldMirrorTheLeaveUsedForRows() {
        givenLeave(TUESDAY, LeavePeriod.AM);
        givenReport(1L, TUESDAY, "接口联调");
        givenReport(2L, WEDNESDAY, "方案评审");

        OaContentBuilder.WeekPlan plan = build(null);

        // 快照记录生成计划时采用的类型 + 时段：同步成功后按它精确标记，同步期间被改过的对不上就不标记
        DailyLeaveService.LeaveSnapshot expected = new DailyLeaveService.LeaveSnapshot(TUESDAY, 2, LeavePeriod.AM.getCode());
        assertEquals(List.of(expected), plan.leaveSnapshots());
        assertEquals(expected, dayOf(plan, TUESDAY).leave());
        assertNull(dayOf(plan, WEDNESDAY).leave(), "没请假的天没有快照");
    }

    @Test
    void buildWeekPlan_noLeave_noSnapshot() {
        givenReport(1L, MONDAY, "需求澄清");

        assertTrue(build(null).leaveSnapshots().isEmpty());
        assertNull(dayOf(build(null), MONDAY).leave());
    }

    // ===================== 同步范围 =====================

    @Test
    void buildWeekPlan_onlyDates_shouldPlanJustThoseDays() {
        givenReport(1L, MONDAY, "需求澄清");
        givenReport(2L, WEDNESDAY, "方案评审");
        givenLeave(THURSDAY, LeavePeriod.FULL_DAY);
        givenLeave(FRIDAY, LeavePeriod.FULL_DAY);

        OaContentBuilder.WeekPlan plan = build(List.of(THURSDAY, FRIDAY));

        assertEquals(List.of(THURSDAY, FRIDAY), datesOf(plan));
        assertEquals("（仅11-26、11-27）", plan.scopeLabel());
    }

    @Test
    void buildWeekPlan_onlyDatesOutOfWeek_ignored() {
        givenReport(1L, MONDAY, "需求澄清");

        OaContentBuilder.WeekPlan plan = build(List.of(MONDAY.minusDays(7), MONDAY.plusDays(7)));

        assertTrue(plan.days().isEmpty());
        assertEquals("（整周）", plan.scopeLabel());
    }

    @Test
    void buildWeekPlan_onlyDatesNullOrEmpty_wholeWeek() {
        givenReport(1L, MONDAY, "需求澄清");
        givenLeave(FRIDAY, LeavePeriod.FULL_DAY);

        assertEquals(List.of(MONDAY, FRIDAY), datesOf(build(null)));
        assertEquals(List.of(MONDAY, FRIDAY), datesOf(build(List.of())));
        assertNull(build(null).onlyDates());
        assertEquals("（整周）", build(null).scopeLabel());
    }

    @Test
    void scopeLabel_singleDayInPlan_useFullDate() {
        givenLeave(THURSDAY, LeavePeriod.FULL_DAY);

        // 整周同步但只有一天有内容：沿用「仅 + 完整日期」，如实反映只填了哪天
        assertEquals("（仅2026-11-26）", build(null).scopeLabel());
        assertEquals("（仅2026-11-26）", build(List.of(THURSDAY)).scopeLabel());
    }

    @Test
    void scopeLabel_allWorkdaysAsOnlyDates_shouldFitStepColumn() {
        for (int i = 0; i < 5; i++) {
            givenLeave(MONDAY.plusDays(i), LeavePeriod.FULL_DAY);
        }
        String label = build(List.of(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY)).scopeLabel();

        // oa_sync_logs.step 仅 50 字符：最长的步骤文案（勾选岗位项目属性自查）加标注也不能超
        assertTrue(("勾选岗位项目属性自查" + label).length() <= 50, "范围标注过长: " + label);
    }

    // ===================== 辅助 =====================

    private OaContentBuilder.WeekPlan build(Collection<LocalDate> onlyDates) {
        OaUserConfig config = new OaUserConfig();
        config.setDevProjectName(DEV_PROJECT);
        config.setLeaveProjectName(LEAVE_PROJECT);
        return builder.buildWeekPlan(USER_ID, MONDAY, config, onlyDates);
    }

    private void givenReport(long id, LocalDate date, String... contents) {
        DailyReport report = new DailyReport();
        report.setId(id);
        report.setUserId(USER_ID);
        report.setReportDate(date);
        reports.add(report);
        List<DailyReportItem> items = new ArrayList<>();
        for (String content : contents) {
            DailyReportItem item = new DailyReportItem();
            item.setContent(content);
            item.setProgress(100);
            items.add(item);
        }
        itemsByReport.put(id, items);
    }

    private void givenLeave(LocalDate date, LeavePeriod period) {
        DailyLeaveRecord leave = new DailyLeaveRecord();
        leave.setUserId(USER_ID);
        leave.setLeaveDate(date);
        leave.setLeaveType(2);
        leave.setPeriod(period.getCode());
        leaves.add(leave);
    }

    private static List<LocalDate> datesOf(OaContentBuilder.WeekPlan plan) {
        return plan.days().stream().map(OaContentBuilder.DayFillPlan::date).toList();
    }

    private static OaContentBuilder.DayFillPlan dayOf(OaContentBuilder.WeekPlan plan, LocalDate date) {
        return plan.days().stream().filter(d -> d.date().equals(date)).findFirst().orElseThrow();
    }

    private static List<OaContentBuilder.FillRow> rowsOf(OaContentBuilder.WeekPlan plan, LocalDate date) {
        return plan.days().stream()
                .filter(d -> d.date().equals(date))
                .findFirst()
                .map(OaContentBuilder.DayFillPlan::rows)
                .orElse(List.of());
    }

    private static void assertRow(OaContentBuilder.FillRow row, String projectName, boolean leave,
                                  String content, double ratio) {
        assertEquals(projectName, row.projectName());
        assertEquals(leave, row.leave());
        assertEquals(content, row.content());
        assertEquals(ratio, row.ratio());
    }
}
