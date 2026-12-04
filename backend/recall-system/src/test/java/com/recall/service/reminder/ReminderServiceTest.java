package com.recall.service.reminder;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.dto.todo.TodoCreateReq;
import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.reminder.impl.ReminderServiceImpl;
import com.recall.service.todo.TodoService;
import com.recall.vo.reminder.ReminderVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;

/**
 * 今日提醒规则测试。
 * <p>
 * 重点：会议/待办/日报/考勤规则是否生成、同一天重复生成不重复、忽略后不再出现、越权 404。
 * 「现在」通过 Spy 固定，避免测试结果依赖运行时刻。
 *
 * @author recall
 */
@Transactional
class ReminderServiceTest extends BaseTest {

    private static final LocalDateTime MORNING = LocalDate.now().atTime(9, 0);
    private static final LocalDateTime EVENING = LocalDate.now().atTime(19, 0);

    @SpyBean
    private ReminderServiceImpl reminderServiceImpl;

    @Autowired
    private OaMeetingService oaMeetingService;
    @Autowired
    private TodoService todoService;
    @Autowired
    private DailyAttendanceService dailyAttendanceService;

    private Long userId;

    @BeforeEach
    void setUp() {
        userId = loginAsNewUser();
    }

    @Test
    void listToday_meetingWithinTwoHours_shouldRemindAsUrgent() {
        LocalDateTime now = LocalDateTime.of(LocalDate.now(), java.time.LocalTime.of(9, 0));
        doReturn(now).when(reminderServiceImpl).now();
        givenMeeting("需求传递会", now.plusHours(1));

        List<ReminderVO> reminders = reminderServiceImpl.listToday();

        ReminderVO meeting = find(reminders, "MEETING");
        assertTrue(meeting.getTitle().contains("需求传递会"));
        assertEquals(2, meeting.getLevel(), "2 小时内开始的会议算紧急");
        assertTrue(meeting.getDetail().contains("24-404"));
    }

    @Test
    void listToday_overdueTodos_shouldAggregateIntoOneUrgentReminder() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        TodoCreateReq req = new TodoCreateReq();
        req.setTitle("写周报");
        todoService.create(req);

        List<ReminderVO> reminders = reminderServiceImpl.listToday();

        ReminderVO todo = find(reminders, "TODO");
        assertTrue(todo.getTitle().contains("1 项未完成"));
        assertTrue(todo.getDetail().contains("写周报"));
        assertEquals(1, todo.getLevel(), "当天创建的不算逾期");
        assertEquals(1, reminders.stream().filter(r -> "TODO".equals(r.getType())).count(), "汇总成一条");
    }

    @Test
    void listToday_after18AndNoReport_shouldRemindDailyReport() {
        doReturn(EVENING).when(reminderServiceImpl).now();

        List<ReminderVO> reminders = reminderServiceImpl.listToday();

        assertTrue(find(reminders, "DAILY_REPORT").getTitle().contains("还没写日报"));
    }

    @Test
    void listToday_before18_shouldNotRemindDailyReport() {
        doReturn(MORNING).when(reminderServiceImpl).now();

        List<ReminderVO> reminders = reminderServiceImpl.listToday();

        assertFalse(reminders.stream().anyMatch(r -> "DAILY_REPORT".equals(r.getType())));
    }

    @Test
    void listToday_yesterdayAbnormalAttendance_shouldRemind() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        DailyAttendanceRecord record = new DailyAttendanceRecord();
        record.setUserId(userId);
        record.setWorkDate(LocalDate.now().minusDays(1));
        record.setDateType("工作日");
        record.setAttendanceResult("异常");
        record.setAttendanceStatus("迟到9分钟");
        dailyAttendanceService.upsert(record);

        List<ReminderVO> reminders = reminderServiceImpl.listToday();

        ReminderVO attendance = find(reminders, "ATTENDANCE");
        assertTrue(attendance.getTitle().contains("迟到9分钟"));
    }

    @Test
    void listToday_calledTwice_shouldNotDuplicate() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        givenMeeting("需求传递会", MORNING.plusHours(1));

        List<ReminderVO> first = reminderServiceImpl.listToday();
        List<ReminderVO> second = reminderServiceImpl.listToday();

        assertEquals(first.size(), second.size());
        assertEquals(first.stream().map(ReminderVO::getType).sorted().toList(),
                second.stream().map(ReminderVO::getType).sorted().toList());
    }

    @Test
    void updateStatus_ignored_shouldDisappearFromToday() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        givenMeeting("需求传递会", MORNING.plusHours(1));
        ReminderVO meeting = find(reminderServiceImpl.listToday(), "MEETING");

        reminderServiceImpl.updateStatus(meeting.getId(), 2);

        assertFalse(reminderServiceImpl.listToday().stream().anyMatch(r -> "MEETING".equals(r.getType())));
    }

    @Test
    void updateStatus_otherUserReminder_shouldThrow404() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        givenMeeting("需求传递会", MORNING.plusHours(1));
        ReminderVO meeting = find(reminderServiceImpl.listToday(), "MEETING");

        loginAsNewUser();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> reminderServiceImpl.updateStatus(meeting.getId(), 1));
        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    void updateStatus_invalidStatus_shouldReject() {
        doReturn(MORNING).when(reminderServiceImpl).now();
        givenMeeting("需求传递会", MORNING.plusHours(1));
        ReminderVO meeting = find(reminderServiceImpl.listToday(), "MEETING");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> reminderServiceImpl.updateStatus(meeting.getId(), 9));
        assertEquals(ResultCode.PARAM_VALIDATE_FAILED.getCode(), ex.getCode());
    }

    // ===================== 辅助 =====================

    private void givenMeeting(String title, LocalDateTime start) {
        oaMeetingService.upsertAll(userId, List.of(new OaMeetingService.MeetingData(
                title + "@" + start, title, start, start.plusHours(1), "24-404小会议", "谢勇伟",
                null, null, null, "普通会议", null, null, null)));
    }

    private static ReminderVO find(List<ReminderVO> reminders, String type) {
        return reminders.stream().filter(r -> type.equals(r.getType())).findFirst().orElseThrow();
    }
}
