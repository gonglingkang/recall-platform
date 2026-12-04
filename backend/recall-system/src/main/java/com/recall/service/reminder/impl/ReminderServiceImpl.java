package com.recall.service.reminder.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.dao.reminder.ReminderMapper;
import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.entity.reminder.Reminder;
import com.recall.enums.TodoStatus;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.daily.DailyReportService;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.oa.OaSyncService;
import com.recall.service.reminder.ReminderService;
import com.recall.service.todo.TodoService;
import com.recall.vo.oa.OaMeetingVO;
import com.recall.vo.oa.OaSyncLogVO;
import com.recall.vo.reminder.ReminderVO;
import com.recall.vo.todo.TodoVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 今日提醒 Service 实现。
 * <p>
 * 提醒事项全部由规则产生（不调用大模型），保证不漏、不编造；规则：
 * 今天的会议、今天/逾期待办、OA 工时截止 24 小时内、18 点后日报未写、昨天考勤异常。
 * 同一天同一来源（source_key）只存一条，重复生成只刷新内容，不重置已读/忽略状态。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReminderServiceImpl implements ReminderService {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MM_DD_HH_MM = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    /** 会议开始前多少小时内算紧急 */
    private static final Duration MEETING_URGENT_WINDOW = Duration.ofHours(2);
    /** OA 工时截止前多少小时内提醒 */
    private static final Duration OA_DEADLINE_WINDOW = Duration.ofHours(24);
    /** 几点以后还没写日报就提醒 */
    private static final int REPORT_REMIND_HOUR = 18;

    private final ReminderMapper reminderMapper;
    private final OaMeetingService oaMeetingService;
    private final TodoService todoService;
    private final OaSyncService oaSyncService;
    private final DailyReportService dailyReportService;
    private final DailyAttendanceService dailyAttendanceService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<ReminderVO> listToday() {
        return listToday(UserContextHolder.requireUserId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<ReminderVO> listToday(Long userId) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = now();
        List<Reminder> generated = new ArrayList<>();
        generated.addAll(meetingReminders(userId, today, now));
        generated.addAll(todoReminders(userId, today, now));
        generated.addAll(oaDeadlineReminders(userId, today, now));
        generated.addAll(dailyReportReminders(userId, today, now));
        generated.addAll(attendanceReminders(userId, today));
        generated.forEach(r -> upsert(userId, r));

        return reminderMapper.selectList(new LambdaQueryWrapper<Reminder>()
                        .eq(Reminder::getUserId, userId)
                        .eq(Reminder::getRemindDate, today)
                        .ne(Reminder::getStatus, 2)
                        .orderByDesc(Reminder::getLevel)
                        .orderByAsc(Reminder::getDueAt)
                        .orderByAsc(Reminder::getId))
                .stream().map(ReminderServiceImpl::toVO).toList();
    }

    @Override
    public void updateStatus(Long id, int status) {
        if (status != 1 && status != 2 && status != 3) {
            throw new BusinessException(ResultCode.PARAM_VALIDATE_FAILED, "提醒状态不合法");
        }
        Long userId = UserContextHolder.requireUserId();
        Reminder reminder = reminderMapper.selectById(id);
        if (reminder == null || !userId.equals(reminder.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "提醒不存在或无权访问");
        }
        reminder.setStatus(status);
        reminderMapper.updateById(reminder);
    }

    // ===================== 规则 =====================

    /** 今天还没开的会议；2 小时内开始的算紧急 */
    private List<Reminder> meetingReminders(Long userId, LocalDate today, LocalDateTime now) {
        return oaMeetingService.listByStartDate(userId, today).stream()
                .filter(m -> m.getEndTime() != null && m.getEndTime().isAfter(now))
                .map(m -> {
                    Reminder r = base(today, "MEETING", "MEETING:" + m.getId() + ":" + today,
                            "会议：" + m.getTitle());
                    r.setDetail(timeRange(m) + (m.getLocation() == null || m.getLocation().isBlank()
                            ? "" : " · " + m.getLocation()));
                    r.setDueAt(m.getStartTime());
                    r.setLevel(Duration.between(now, m.getStartTime()).compareTo(MEETING_URGENT_WINDOW) <= 0 ? 2 : 1);
                    return r;
                }).toList();
    }

    /** 今天未完成的待办（含历史逾期）；只汇总一条，避免刷屏 */
    private List<Reminder> todoReminders(Long userId, LocalDate today, LocalDateTime now) {
        List<TodoVO> pending = todoService.listTodayForUser(userId).stream()
                .filter(t -> TodoStatus.PENDING.getValue().equals(t.getStatus()))
                .toList();
        if (pending.isEmpty()) {
            return List.of();
        }
        long overdue = pending.stream()
                .filter(t -> t.getCreatedAt() != null && t.getCreatedAt().isBefore(today.atStartOfDay()))
                .count();
        Reminder r = base(today, "TODO", "TODO:" + today,
                "待办：今天还有 " + pending.size() + " 项未完成" + (overdue > 0 ? "（逾期 " + overdue + " 项）" : ""));
        r.setDetail(pending.stream().limit(5).map(TodoVO::getTitle).collect(Collectors.joining("、"))
                + (pending.size() > 5 ? " 等" : ""));
        r.setLevel(overdue > 0 ? 2 : 1);
        return List.of(r);
    }

    /** OA 工时提交截止 24 小时内且尚未提交 */
    private List<Reminder> oaDeadlineReminders(Long userId, LocalDate today, LocalDateTime now) {
        List<Reminder> result = new ArrayList<>();
        for (LocalDate week : List.of(today, today.minusWeeks(1))) {
            OaSyncLogVO status = oaSyncService.getStatus(userId, week);
            if (status == null || status.getDeadline() == null || Boolean.TRUE.equals(status.getOaSubmitted())) {
                continue;
            }
            LocalDateTime deadline = status.getDeadline();
            if (deadline.isAfter(now) && Duration.between(now, deadline).compareTo(OA_DEADLINE_WINDOW) <= 0) {
                Reminder r = base(today, "OA_DEADLINE",
                        "OA_DEADLINE:" + status.getWeekStart() + ":" + deadline,
                        "OA 工时截止：" + MM_DD_HH_MM.format(deadline));
                r.setDetail("还有约 " + Math.max(1, Duration.between(now, deadline).toHours()) + " 小时，记得在 OA 提交");
                r.setDueAt(deadline);
                r.setLevel(2);
                result.add(r);
            }
        }
        return result;
    }

    /** 18 点后当天还没写日报 */
    private List<Reminder> dailyReportReminders(Long userId, LocalDate today, LocalDateTime now) {
        if (now.getHour() < REPORT_REMIND_HOUR) {
            return List.of();
        }
        if (!dailyReportService.listByDateRange(userId, today, today).isEmpty()) {
            return List.of();
        }
        Reminder r = base(today, "DAILY_REPORT", "DAILY_REPORT:" + today, "今天还没写日报");
        r.setDetail("写两句再保存，明早同步 OA 时就不用临时凑");
        r.setLevel(1);
        return List.of(r);
    }

    /** 昨天考勤异常（迟到/缺勤/未打卡） */
    private List<Reminder> attendanceReminders(Long userId, LocalDate today) {
        DailyAttendanceRecord record = dailyAttendanceService.getByDate(userId, today.minusDays(1));
        if (record == null || !"异常".equals(record.getAttendanceResult())) {
            return List.of();
        }
        Reminder r = base(today, "ATTENDANCE", "ATTENDANCE:" + record.getWorkDate(),
                "昨天考勤异常：" + (record.getAttendanceStatus() == null ? "异常" : record.getAttendanceStatus()));
        r.setDetail("需要补卡或写说明的话今天处理掉");
        r.setLevel(1);
        return List.of(r);
    }

    // ===================== 辅助 =====================

    /** 当前时间；单列便于测试固定「现在」（如验证 18 点后的日报提醒） */
    public LocalDateTime now() {
        return LocalDateTime.now();
    }

    private static Reminder base(LocalDate today, String type, String sourceKey, String title) {
        Reminder r = new Reminder();
        r.setRemindDate(today);
        r.setType(type);
        r.setSourceKey(sourceKey);
        r.setTitle(title);
        r.setLevel(1);
        r.setStatus(0);
        return r;
    }

    /** 同一来源只存一条：已存在则刷新内容，保留已读/忽略状态 */
    private void upsert(Long userId, Reminder r) {
        Reminder existing = reminderMapper.selectOne(new LambdaQueryWrapper<Reminder>()
                .eq(Reminder::getUserId, userId)
                .eq(Reminder::getRemindDate, r.getRemindDate())
                .eq(Reminder::getSourceKey, r.getSourceKey()));
        if (existing == null) {
            r.setUserId(userId);
            reminderMapper.insert(r);
            return;
        }
        existing.setTitle(r.getTitle());
        existing.setDetail(r.getDetail());
        existing.setDueAt(r.getDueAt());
        existing.setLevel(r.getLevel());
        reminderMapper.updateById(existing);
    }

    private static String timeRange(OaMeetingVO m) {
        return HHMM.format(m.getStartTime()) + "-" + HHMM.format(m.getEndTime());
    }

    private static ReminderVO toVO(Reminder r) {
        ReminderVO vo = new ReminderVO();
        vo.setId(r.getId());
        vo.setType(r.getType());
        vo.setTitle(r.getTitle());
        vo.setDetail(r.getDetail());
        vo.setDueAt(r.getDueAt());
        vo.setLevel(r.getLevel());
        vo.setStatus(r.getStatus());
        return vo;
    }
}
