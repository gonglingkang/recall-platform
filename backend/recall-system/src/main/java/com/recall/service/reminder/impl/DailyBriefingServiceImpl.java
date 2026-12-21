package com.recall.service.reminder.impl;

import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.enums.TodoStatus;
import com.recall.service.category.CategoryService;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.daily.DailyReportService;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.oa.OaSyncService;
import com.recall.service.reminder.DailyBriefingService;
import com.recall.service.requirement.RequirementDocumentService;
import com.recall.service.todo.TodoService;
import com.recall.vo.oa.OaMeetingVO;
import com.recall.vo.oa.OaSyncLogVO;
import com.recall.vo.requirement.RequirementDocumentVO;
import com.recall.vo.todo.TodoVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 每日简报实现：今天收集到的文档 + 今天的会议 + 今天优先做的事 + 近期打卡异常。
 * <p>
 * 规则负责取数据，正文措辞由大模型组织（失败回退规则文案）。
 * 会议当天自动生成的会议待办不重复列出（会议已在会议区展示）。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyBriefingServiceImpl implements DailyBriefingService {

    private static final DateTimeFormatter DATE_TITLE = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    /** 「今天优先做」最多列几条 */
    private static final int MAX_TODOS = 5;
    /** OA 工时截止提醒窗口 */
    private static final Duration OA_DEADLINE_WINDOW = Duration.ofHours(24);
    private static final int REPORT_REMIND_HOUR = 18;

    private final RequirementDocumentService requirementDocumentService;
    private final OaMeetingService oaMeetingService;
    private final TodoService todoService;
    private final OaSyncService oaSyncService;
    private final DailyReportService dailyReportService;
    private final CategoryService categoryService;
    private final com.recall.service.llm.LlmService llmService;
    private final DailyAttendanceService attendanceService;

    /** 「今天优先做」只看这两类待办：公司待办优先，没有才看学习待办 */
    private static final String COMPANY_CATEGORY = "公司待办";
    private static final String STUDY_CATEGORY = "学习待办";

    /** 早间简报：规则只负责取数据，措辞与结构交给大模型 */
    private static final String MORNING_SYSTEM_PROMPT = """
            你是一位二十岁出头、亲切活泼的姐姐，正在帮用户梳理今天要做什么，语气温柔又有元气，让用户看了心情舒畅、工作顺心。
            要求：
            1. 只使用用户提供的数据，不得编造任何事实；
            2. 中文，直接输出 markdown 正文，不要代码块、不要解释你的写作过程；
            3. 不要套固定模板：结构、小标题、措辞可以按当天内容自然组织，简洁优先；
            4. 有文档就给可点击的 markdown 链接，有会议就写清时间与地点，有待办就点明优先级与是否逾期；
            5. 没有数据的部分直接略过，不要写「暂无」凑结构；
            6. 语气可以带一点「呀、啦、哦」和少量 emoji，关心但不暧昧、不油腻、不堆网络梗；数据本身要准确；
            7. **企业微信机器人不渲染 markdown 表格，禁止使用表格**；列表用「- 」短句，重点可用 **加粗** 或 ## 小标题；
            8. 整体控制在 60 行以内，适合手机阅读。
            """;

    /** 晚间回顾：同样由大模型组织语言 */
    private static final String EVENING_SYSTEM_PROMPT = """
            你是一位二十岁出头、亲切活泼的姐姐，正在和用户一起回顾今天，语气温柔又有元气，让用户感到被关心、心情放松。
            要求：
            1. 只使用用户提供的数据，不得编造任何事实；
            2. 中文，直接输出 markdown 正文，不要代码块、不要解释写作过程；
            3. 不要套固定模板：可按「会议 / 待办」自然分段，也可以写成一段简洁总结，重点清晰；
            4. 数据里没有的部分直接略过；
            5. 语气可以带一点「呀、啦、哦」和少量 emoji，关心但不暧昧、不油腻；数据本身要准确；
            6. **企业微信机器人不渲染 markdown 表格，禁止使用表格**；列表用「- 」短句，重点可用 **加粗**；
            7. 整体控制在 40 行以内，适合手机阅读。
            """;

    @Override
    public String buildMarkdown(Long userId) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();

        List<RequirementDocumentVO> documents = requirementDocumentService.listMinutesCollectedOn(userId, today);
        List<OaMeetingVO> meetings = oaMeetingService.listByStartDate(userId, today).stream()
                .filter(m -> m.getEndTime() != null && m.getEndTime().isAfter(now))
                .toList();
        List<TodoVO> todos = pickPriorityTodos(userId, meetings);
        String extra = extraReminders(userId, today, now);
        List<DailyAttendanceRecord> attendanceIssues = recentAttendanceIssues(userId, today);

        if (documents.isEmpty() && meetings.isEmpty() && todos.isEmpty() && extra == null
                && attendanceIssues.isEmpty()) {
            return null;
        }
        String llmContent = chat(MORNING_SYSTEM_PROMPT,
                morningData(today, documents, meetings, todos, extra, attendanceIssues));
        if (llmContent != null) {
            return llmContent;
        }
        return ruleMorning(today, documents, meetings, todos, extra, attendanceIssues);
    }

    @Override
    public String buildEveningMarkdown(Long userId) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        List<OaMeetingVO> meetings = oaMeetingService.listAllByStartDate(userId, today);
        List<OaMeetingVO> attended = meetings.stream()
                .filter(m -> (m.getStatus() == null || m.getStatus() == 0)
                        && m.getEndTime() != null && m.getEndTime().isBefore(now))
                .toList();
        List<OaMeetingVO> cancelled = meetings.stream()
                .filter(m -> m.getStatus() != null && m.getStatus() == 1)
                .toList();
        List<TodoVO> completed = todoService.listCompletedOnForCategories(
                userId, today, categoryService.listCategoryTreeIds(userId, COMPANY_CATEGORY));
        if (attended.isEmpty() && cancelled.isEmpty() && completed.isEmpty()) {
            return null;
        }
        String llmContent = chat(EVENING_SYSTEM_PROMPT, eveningData(today, attended, cancelled, completed));
        if (llmContent != null) {
            return llmContent;
        }
        return ruleEvening(today, attended, cancelled, completed);
    }

    /** 调大模型；失败或空输出返回 null，由调用方回退规则文案 */
    private String chat(String systemPrompt, String userPrompt) {
        try {
            String content = llmService.chat(systemPrompt, userPrompt);
            return content == null || content.isBlank() ? null : content.trim();
        } catch (Exception e) {
            log.warn("每日简报大模型生成失败，回退规则文案: {}", e.getMessage());
            return null;
        }
    }

    /** 早间素材（纯文本，交给模型组织语言） */
    private String morningData(LocalDate today, List<RequirementDocumentVO> documents,
                               List<OaMeetingVO> meetings, List<TodoVO> todos, String extra,
                               List<DailyAttendanceRecord> attendanceIssues) {
        StringBuilder sb = new StringBuilder();
        sb.append("日期：").append(today.format(DATE_TITLE)).append(" ")
                .append(WEEKDAYS[today.getDayOfWeek().getValue() - 1]).append("\n\n");
        if (!documents.isEmpty()) {
            sb.append("今天收集到的文档：\n");
            documents.forEach(d -> sb.append("- ").append(d.getTitle()).append(" | ").append(d.getUrl()).append("\n"));
            sb.append("\n");
        }
        if (!meetings.isEmpty()) {
            sb.append("今天的会议：\n");
            meetings.forEach(m -> sb.append("- ").append(HHMM.format(m.getStartTime())).append("-")
                    .append(HHMM.format(m.getEndTime())).append(" ").append(m.getTitle())
                    .append(m.getLocation() == null || m.getLocation().isBlank() ? "" : " | " + m.getLocation())
                    .append("\n"));
            sb.append("\n");
        }
        if (!todos.isEmpty()) {
            sb.append("今天优先做的事（已按优先级筛过）：\n");
            todos.forEach(t -> sb.append("- ").append(priorityTag(t.getPriority()))
                    .append(t.getTitle()).append(overdueSuffix(t, today)).append("\n"));
            sb.append("\n");
        }
        if (!attendanceIssues.isEmpty()) {
            sb.append("最近 7 天打卡异常（如有需要补卡或写说明）：\n");
            for (DailyAttendanceRecord r : attendanceIssues) {
                sb.append("- ").append(r.getWorkDate().format(DATE_TITLE)).append(" ")
                        .append(attendanceStatusText(r)).append("\n");
            }
            sb.append("\n");
        }
        if (extra != null) {
            sb.append("其他提醒：\n").append(extra);
        }
        return sb.toString();
    }

    /** 晚间素材 */
    private String eveningData(LocalDate today, List<OaMeetingVO> attended,
                               List<OaMeetingVO> cancelled, List<TodoVO> completed) {
        StringBuilder sb = new StringBuilder();
        sb.append("日期：").append(today.format(DATE_TITLE)).append(" ")
                .append(WEEKDAYS[today.getDayOfWeek().getValue() - 1]).append("\n\n");
        if (!attended.isEmpty()) {
            sb.append("已参加的会议：\n");
            attended.forEach(m -> sb.append("- ").append(HHMM.format(m.getStartTime())).append("-")
                    .append(HHMM.format(m.getEndTime())).append(" ").append(m.getTitle()).append("\n"));
            sb.append("\n");
        }
        if (!cancelled.isEmpty()) {
            sb.append("被取消的会议：\n");
            cancelled.forEach(m -> sb.append("- ").append(m.getTitle()).append("\n"));
            sb.append("\n");
        }
        if (!completed.isEmpty()) {
            sb.append("今天完成的公司待办：\n");
            completed.forEach(t -> sb.append("- ").append(priorityTag(t.getPriority()))
                    .append(t.getTitle()).append("\n"));
        }
        return sb.toString();
    }

    /** 规则文案兜底（大模型不可用时） */
    private String ruleMorning(LocalDate today, List<RequirementDocumentVO> documents,
                               List<OaMeetingVO> meetings, List<TodoVO> todos, String extra,
                               List<DailyAttendanceRecord> attendanceIssues) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 今天（").append(today.format(DATE_TITLE)).append(" ")
                .append(WEEKDAYS[today.getDayOfWeek().getValue() - 1]).append("）\n");

        sb.append("\n### 📄 今天收集到的文档（").append(documents.size()).append("）\n");
        if (documents.isEmpty()) {
            sb.append("- 今天暂无新收集的文档\n");
        } else {
            documents.forEach(d -> sb.append("- [").append(d.getTitle()).append("](")
                    .append(d.getUrl()).append(")\n"));
        }

        sb.append("\n### 📅 今天的会议（").append(meetings.size()).append("）\n");
        if (meetings.isEmpty()) {
            sb.append("- 今天没有会议\n");
        } else {
            meetings.forEach(m -> sb.append("- **").append(HHMM.format(m.getStartTime())).append("-")
                    .append(HHMM.format(m.getEndTime())).append("** ").append(m.getTitle())
                    .append(m.getLocation() == null || m.getLocation().isBlank() ? "" : " · " + m.getLocation())
                    .append("\n"));
        }

        sb.append("\n### ✅ 今天优先做（").append(todos.size()).append("）\n");
        if (todos.isEmpty()) {
            sb.append("- 今天没有待办\n");
        } else {
            for (TodoVO t : todos) {
                sb.append("- ").append(priorityTag(t.getPriority()))
                        .append(t.getTitle()).append(overdueSuffix(t, today)).append("\n");
            }
        }

        if (!attendanceIssues.isEmpty()) {
            sb.append("\n### 🕘 打卡异常\n");
            for (DailyAttendanceRecord r : attendanceIssues) {
                sb.append("- ").append(r.getWorkDate().format(DATE_TITLE)).append(" ")
                        .append(attendanceStatusText(r)).append("\n");
            }
        }

        if (extra != null) {
            sb.append("\n### ⏰ 别忘了\n").append(extra);
        }

        return sb.toString();
    }

    /** 规则文案兜底（晚间） */
    private String ruleEvening(LocalDate today, List<OaMeetingVO> attended,
                               List<OaMeetingVO> cancelled, List<TodoVO> completed) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 今天回顾（").append(today.format(DATE_TITLE)).append(" ")
                .append(WEEKDAYS[today.getDayOfWeek().getValue() - 1]).append("）\n");

        sb.append("\n### ✅ 已参加的会议（").append(attended.size()).append("）\n");
        if (attended.isEmpty()) {
            sb.append("- 今天没有已参加的会议\n");
        } else {
            attended.forEach(m -> sb.append("- **").append(HHMM.format(m.getStartTime())).append("-")
                    .append(HHMM.format(m.getEndTime())).append("** ").append(m.getTitle()).append("\n"));
        }

        sb.append("\n### ❌ 已取消的会议（").append(cancelled.size()).append("）\n");
        if (cancelled.isEmpty()) {
            sb.append("- 今天没有被取消的会议\n");
        } else {
            cancelled.forEach(m -> sb.append("- ").append(m.getTitle()).append("\n"));
        }

        sb.append("\n### ✅ 已完成的待办（").append(completed.size()).append("）\n");
        if (completed.isEmpty()) {
            sb.append("- 今天没有完成的公司待办\n");
        } else {
            completed.stream().limit(10).forEach(t -> sb.append("- ")
                    .append(priorityTag(t.getPriority())).append(t.getTitle()).append("\n"));
            if (completed.size() > 10) {
                sb.append("- …另有 ").append(completed.size() - 10).append(" 项\n");
            }
        }
        return sb.toString();
    }

    /**
     * 今天优先做的事：只在「公司待办」和「学习待办」两类里取——
     * 公司待办有未完成项就只列公司待办；没有才回落到学习待办。会议自动生成的待办不重复列。
     */
    private List<TodoVO> pickPriorityTodos(Long userId, List<OaMeetingVO> meetings) {
        Set<String> meetingTitles = meetings.stream()
                .map(m -> normalize(m.getTitle()))
                .collect(Collectors.toSet());
        List<TodoVO> pending = todoService.listTodayForUser(userId).stream()
                .filter(t -> TodoStatus.PENDING.getValue().equals(t.getStatus()))
                .filter(t -> !meetingTitles.contains(normalize(t.getTitle())))
                .toList();

        List<TodoVO> company = topTodos(pending, categoryService.listCategoryTreeIds(userId, COMPANY_CATEGORY));
        if (!company.isEmpty()) {
            return company;
        }
        return topTodos(pending, categoryService.listCategoryTreeIds(userId, STUDY_CATEGORY));
    }

    /**
     * 过滤出目标分类（含子分类）的待办：只取当前最高优先级那一档——
     * 有高优先级就只列高的，没有高才列中，最后才是低；同一档内逾期优先、创建早在前。
     */
    private static List<TodoVO> topTodos(List<TodoVO> todos, List<Long> categoryIds) {
        if (categoryIds == null || categoryIds.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = Set.copyOf(categoryIds);
        List<TodoVO> inCategory = todos.stream()
                .filter(t -> t.getCategoryId() != null && ids.contains(t.getCategoryId()))
                .toList();
        if (inCategory.isEmpty()) {
            return List.of();
        }
        int bestWeight = inCategory.stream().mapToInt(t -> priorityWeight(t.getPriority())).max().orElse(0);
        return inCategory.stream()
                .filter(t -> priorityWeight(t.getPriority()) == bestWeight)
                .sorted(Comparator
                        .comparing((TodoVO t) -> isOverdue(t) ? 0 : 1)
                        .thenComparing(TodoVO::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(MAX_TODOS)
                .toList();
    }

    /** ⏰ 别忘了：OA 工时截止 24 小时内、18 点后日报未写；没有返回 null */
    private String extraReminders(Long userId, LocalDate today, LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        for (LocalDate week : List.of(today, today.minusWeeks(1))) {
            OaSyncLogVO status = oaSyncService.getStatus(userId, week);
            if (status == null || status.getDeadline() == null || Boolean.TRUE.equals(status.getOaSubmitted())) {
                continue;
            }
            LocalDateTime deadline = status.getDeadline();
            if (deadline.isAfter(now) && Duration.between(now, deadline).compareTo(OA_DEADLINE_WINDOW) <= 0) {
                sb.append("- OA 工时截止 ").append(deadline.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")))
                        .append("，记得提交\n");
            }
        }
        if (now.getHour() >= REPORT_REMIND_HOUR
                && dailyReportService.listByDateRange(userId, today, today).isEmpty()) {
            sb.append("- 今天还没写日报\n");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 最近 7 天（含今天）的考勤异常记录，最多 3 条，供晨报提醒 */
    private List<DailyAttendanceRecord> recentAttendanceIssues(Long userId, LocalDate today) {
        List<LocalDate> dates = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            dates.add(today.minusDays(i));
        }
        Map<LocalDate, DailyAttendanceRecord> records = attendanceService.mapByDates(userId, dates);
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        return records.values().stream()
                .filter(r -> "异常".equals(r.getAttendanceResult()))
                .sorted(Comparator.comparing(DailyAttendanceRecord::getWorkDate).reversed())
                .limit(3)
                .toList();
    }

    /** 考勤异常展示文案：优先出勤状态（如「迟到6分钟」），没有就用打卡时间 */
    private static String attendanceStatusText(DailyAttendanceRecord r) {
        if (r.getAttendanceStatus() != null && !r.getAttendanceStatus().isBlank()) {
            return r.getAttendanceStatus();
        }
        String in = r.getClockIn() == null || r.getClockIn().isBlank() ? "未打卡" : r.getClockIn();
        String out = r.getClockOut() == null || r.getClockOut().isBlank() ? "未打卡" : r.getClockOut();
        return "上班 " + in + " / 下班 " + out;
    }

    private static String priorityTag(String priority) {        if ("high".equals(priority)) {
            return "【高】";
        }
        if ("low".equals(priority)) {
            return "【低】";
        }
        return "【中】";
    }

    private static int priorityWeight(String priority) {
        if ("high".equals(priority)) {
            return 3;
        }
        return "low".equals(priority) ? 1 : 2;
    }

    private static boolean isOverdue(TodoVO t) {
        return t.getCreatedAt() != null && t.getCreatedAt().toLocalDate().isBefore(LocalDate.now());
    }

    private static String overdueSuffix(TodoVO t, LocalDate today) {
        if (!isOverdue(t)) {
            return "";
        }
        long days = ChronoUnit.DAYS.between(t.getCreatedAt().toLocalDate(), today);
        return days > 1 ? "（逾期 " + days + " 天）" : "（逾期）";
    }

    private static String normalize(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\p{Punct}，。、；：（）《》【】]", "");
    }
}
