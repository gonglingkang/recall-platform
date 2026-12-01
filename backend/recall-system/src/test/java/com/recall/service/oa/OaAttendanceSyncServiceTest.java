package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.dao.oa.OaSyncLogMapper;
import com.recall.dto.daily.DailyLeaveSaveReq;
import com.recall.dto.daily.DailyReportItemReq;
import com.recall.dto.daily.DailyReportSaveReq;
import com.recall.dto.oa.OaConfigSaveReq;
import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.entity.daily.DailyLeaveRecord;
import com.recall.entity.oa.OaSyncLog;
import com.recall.entity.oa.OaUserConfig;
import com.recall.enums.LeavePeriod;
import com.recall.enums.LeaveType;
import com.recall.enums.OaSyncStatus;
import com.recall.enums.OaSyncTriggerType;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.daily.DailyLeaveService;
import com.recall.service.daily.DailyReportService;
import com.recall.service.oa.browser.OaAttendanceClient;
import com.recall.service.oa.browser.OaSyncExecutor;
import com.recall.service.oa.browser.OaUserLockManager;
import com.recall.vo.oa.OaSyncLogVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * OA 考勤抓取 → 请假识别 → OA 工时同步 链路测试。
 * <p>
 * 重点：请假审批可能晚于次日——出勤异常且没有请假的日期要重查，没写进 OA 的请假要每天重试，
 * 同步成功才标记「已写入」；以及补录范围（跨月后才抓到的考勤）、跨周串行、数据隔离。
 * OA 浏览器一律不真正打开：考勤抓取客户端与工时同步执行器均 Mock；
 * 「今天」通过 Spy 固定，除标注按真实时钟的用例外不依赖真实日期。
 *
 * @author recall
 */
@Transactional
class OaAttendanceSyncServiceTest extends BaseTest {

    /** 2026-12-01（周二）：11 月最后一周为 11-23（周一）~ 11-27（周五），请假跟进窗口为 11-17 ~ 12-01 */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate NOV_16 = LocalDate.of(2026, 11, 16);
    private static final LocalDate NOV_17 = LocalDate.of(2026, 11, 17);
    private static final LocalDate NOV_23 = LocalDate.of(2026, 11, 23);
    private static final LocalDate NOV_24 = LocalDate.of(2026, 11, 24);
    private static final LocalDate NOV_25 = LocalDate.of(2026, 11, 25);
    private static final LocalDate NOV_26 = LocalDate.of(2026, 11, 26);
    private static final LocalDate NOV_27 = LocalDate.of(2026, 11, 27);
    private static final LocalDate NOV_28 = LocalDate.of(2026, 11, 28);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

    @SpyBean
    private OaAttendanceSyncService attendanceSyncService;
    @SpyBean
    private OaSyncService oaSyncService;
    @MockBean
    private OaAttendanceClient oaAttendanceClient;
    @MockBean
    private OaSyncExecutor oaSyncExecutor;

    @Autowired
    private OaConfigService oaConfigService;
    @Autowired
    private DailyAttendanceService dailyAttendanceService;
    @Autowired
    private DailyLeaveService dailyLeaveService;
    @Autowired
    private DailyReportService dailyReportService;
    @Autowired
    private OaUserLockManager oaUserLockManager;
    @Autowired
    private OaSyncLogMapper oaSyncLogMapper;

    private Long userId;
    private OaUserConfig config;

    @BeforeEach
    void setUp() {
        userId = loginAsNewUser();
        saveOaConfig(true);
        config = oaConfigService.loadByUserId(userId);
        doReturn(TODAY).when(attendanceSyncService).today();
        // 不真正抓取：默认 OA 没有任何数据（需要「OA 已更新」的用例单独打桩）
        when(oaAttendanceClient.fetchDays(any(), any(), any(), any(), anyBoolean())).thenReturn(Map.of());
    }

    // ===================== 请假识别：跨月补录 =====================

    @Test
    void syncUser_onFirstDayOfMonth_shouldBackfillLastMonthLeave() {
        // 11-25 ~ 11-30 的考勤停机期间没抓，12-01（月初第一天）才入库，其中 26、27 两天年假
        givenAttendance(userId, NOV_25, "异常", "迟到9分钟", "08:39:10", "17:58:06");
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_30, "正常", "正常出勤", "08:28:46", "17:38:19");
        stubSync(runningVo());

        assertTrue(attendanceSyncService.syncUser(config));

        assertLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY, "OA考勤同步：年假7.50小时");
        assertLeave(NOV_27, LeaveType.ANNUAL, LeavePeriod.FULL_DAY, "OA考勤同步：年假7.50小时");
        assertNull(dailyLeaveService.getByDate(userId, NOV_25), "迟到不是请假");
        assertNull(dailyLeaveService.getByDate(userId, NOV_30), "正常出勤不是请假");
    }

    @Test
    void syncUser_halfDayLeave_shouldInferPeriodFromClock() {
        // 中午前离开 → 下午假（OA 占比 0.53）；中午后到岗 → 上午假（OA 占比 0.47）
        givenAttendance(userId, NOV_23, "正常", "病假4.00小时", "08:33:15", "12:06:59");
        givenAttendance(userId, NOV_24, "正常", "病假3.50小时", "13:10:00", "17:38:16");

        attendanceSyncService.syncUser(config);

        assertLeave(NOV_23, LeaveType.SICK, LeavePeriod.PM, "OA考勤同步：病假4.00小时");
        assertLeave(NOV_24, LeaveType.SICK, LeavePeriod.AM, "OA考勤同步：病假3.50小时");
    }

    @Test
    void syncUser_manualLeaveExists_shouldKeepItAndSyncBothDays() {
        DailyLeaveSaveReq manual = new DailyLeaveSaveReq();
        manual.setLeaveType(LeaveType.PERSONAL.getCode());
        manual.setPeriod(LeavePeriod.AM.getCode());
        manual.setReason("家里有事");
        dailyLeaveService.save(NOV_26, manual);
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        // 手动录入的请假绝不被 OA 考勤覆盖
        DailyLeaveRecord kept = dailyLeaveService.getByDate(userId, NOV_26);
        assertEquals(LeaveType.PERSONAL, LeaveType.of(kept.getLeaveType()));
        assertEquals(LeavePeriod.AM, LeavePeriod.of(kept.getPeriod()));
        assertEquals("家里有事", kept.getReason());
        // 手动录的（尚未写入 OA）和新识别的同周两天合并成一次同步
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_26, NOV_27)), any());
    }

    @Test
    void syncUser_otherUserLeave_shouldNotBeTouched() {
        // 他人同样有未写入 OA 的请假和年假考勤：只处理当前用户自己的，也不替他人触发同步
        Long otherId = loginAsNewUser();
        givenAttendance(otherId, NOV_26, "正常", "年假7.50小时", null, null);
        saveLeave(otherId, NOV_27, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        assertLeave(NOV_27, LeaveType.ANNUAL, LeavePeriod.FULL_DAY, "OA考勤同步：年假7.50小时");
        assertNull(dailyLeaveService.getByDate(otherId, NOV_26), "他人考勤不应被补录");
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_27)), any());
        verify(oaSyncService, never()).startSync(eq(otherId), any(), any(), any(), any());
    }

    // ===================== 审批晚于次日：考勤持续重查 =====================

    @Test
    void syncUser_leaveNotApprovedYet_shouldRecordAbsenceWithoutSyncing() {
        // 请假还没审批：OA 考勤先记成缺勤，平台照实入库，不识别请假也不去同步
        givenAttendance(userId, NOV_26, "异常", "缺勤7.50小时", null, null);

        attendanceSyncService.syncUser(config);

        assertNull(dailyLeaveService.getByDate(userId, NOV_26), "未审批不能当成请假");
        verifyNoInteractions(oaSyncService);
        // 但这一天要进入重查名单，审批通过后才能发现
        assertTrue(fetchedDates().contains(NOV_26));
    }

    @Test
    void syncUser_leaveApprovedAfterFirstFetch_shouldRecognizeOnRefetchAndSync() {
        // 次日 08:00 抓到的是缺勤；之后 OA 审批通过，把那天改成了年假
        givenAttendance(userId, NOV_26, "异常", "缺勤7.50小时", null, null);
        givenAttendance(userId, NOV_23, "正常", "正常出勤", "08:33:13", "17:36:47");
        when(oaAttendanceClient.fetchDays(any(), any(), any(),
                argThat((List<LocalDate> dates) -> dates.contains(NOV_26)), anyBoolean()))
                .thenReturn(Map.of(NOV_26, new OaAttendanceClient.AttendanceRow(
                        NOV_26, "工作日", null, null, "正常", "年假7.50小时", true)));
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        // 考勤被覆盖成 OA 的最新状态，请假被识别，并触发同步
        DailyAttendanceRecord refreshed = dailyAttendanceService.getByDate(userId, NOV_26);
        assertEquals("年假7.50小时", refreshed.getAttendanceStatus());
        assertEquals("正常", refreshed.getAttendanceResult());
        assertLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY, "OA考勤同步：年假7.50小时");
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_26)), any());
    }

    @Test
    void syncUser_abnormalDaysWithoutLeave_shouldBeRefetched() {
        givenAttendance(userId, NOV_23, "正常", "正常出勤", "08:33:13", "17:36:47");
        givenAttendance(userId, NOV_24, "异常", "迟到9分钟", "08:39:10", "18:26:00");
        givenAttendance(userId, NOV_25, "异常", "缺勤4.00小时", "08:33:57", "12:14:58");
        givenAttendance(userId, NOV_26, "正常", null, "08:33:13", "17:36:47");

        attendanceSyncService.syncUser(config);

        // 正常出勤不重查；出勤不正常且没有请假的都重查（不按具体文案枚举，OA 对待审批请假的措辞不确定）
        List<LocalDate> fetched = fetchedDates();
        assertFalse(fetched.contains(NOV_23), "正常出勤不应重查");
        assertTrue(fetched.contains(NOV_24));
        assertTrue(fetched.contains(NOV_25));
        assertTrue(fetched.contains(NOV_26));
        // 重查后 OA 仍是这些状态：都不是请假，不建记录、不触发同步
        assertNull(dailyLeaveService.getByDate(userId, NOV_24));
        assertNull(dailyLeaveService.getByDate(userId, NOV_25));
        assertNull(dailyLeaveService.getByDate(userId, NOV_26));
        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_leaveAlreadyKnownOrNormal_shouldNotBeRefetched() {
        givenAttendance(userId, NOV_23, "正常", "年假7.50小时", null, null);      // 考勤已是请假，补录会接手
        givenAttendance(userId, NOV_24, "正常", "正常出勤", "08:39:10", "18:26:00");
        givenAttendance(userId, NOV_25, "异常", "缺勤4.00小时", "08:33:57", "12:14:58");
        saveLeave(NOV_25, LeaveType.PERSONAL, LeavePeriod.PM);                    // 已手动录了假
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        List<LocalDate> fetched = fetchedDates();
        assertFalse(fetched.contains(NOV_23), "考勤已是请假不必重查");
        assertFalse(fetched.contains(NOV_24), "正常出勤不必重查");
        assertFalse(fetched.contains(NOV_25), "已有请假记录不必重查");
        // 两条请假都还没写进 OA → 都同步（新识别的 23 号 + 手动录的 25 号）
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_23, NOV_25)), any());
    }

    @Test
    void syncUser_abnormalDayBeyondFollowUpWindow_shouldNotBeRefetched() {
        givenAttendance(userId, NOV_16, "异常", "缺勤7.50小时", null, null);      // 15 天前：已出跟进窗口
        givenAttendance(userId, NOV_17, "异常", "缺勤7.50小时", null, null);      // 14 天前：窗口边界

        attendanceSyncService.syncUser(config);

        List<LocalDate> fetched = fetchedDates();
        assertFalse(fetched.contains(NOV_16), "出窗口的不再重查");
        assertTrue(fetched.contains(NOV_17), "窗口最后一天仍要重查");
    }

    // ===================== 没写进 OA 的请假：每天重试 =====================

    @Test
    void syncUser_unsyncedLeaveFromEarlierRun_shouldRetrySync() {
        // 上次运行已识别出请假，但同步没成功（「已写入」标记仍为空）；本次没有任何新识别
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);
        saveLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        assertFalse(fetchedDates().contains(NOV_26), "考勤已是请假，不必重查");
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_26)), any());
    }

    @Test
    void syncUser_leaveAlreadyWrittenToOa_shouldNotRetry() {
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);
        saveLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        dailyLeaveService.markOaSynced(userId, List.of(leaveSnapshot(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY)));

        attendanceSyncService.syncUser(config);

        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_unsyncedLeaveOnWeekend_shouldNotSync() {
        // 周六：OA 工时表单没有这一行，同步只会产出一条「无需同步」的成功日志，必须提前排除
        saveLeave(NOV_28, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);

        attendanceSyncService.syncUser(config);

        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_unsyncedLeaveBeyondFollowUpWindow_shouldNotRetry() {
        saveLeave(NOV_16, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);      // 15 天前：出窗口
        saveLeave(NOV_17, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);      // 14 天前：窗口边界
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        verify(oaSyncService).startSync(eq(userId), eq(NOV_16), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_17)), any());
        verify(oaSyncService, times(1)).startSync(anyLong(), any(), any(), any(), any());
    }

    @Test
    void syncUser_autoSyncOff_shouldBackfillLeaveWithoutSyncing() {
        saveOaConfig(false);
        OaUserConfig off = oaConfigService.loadByUserId(userId);
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);

        attendanceSyncService.syncUser(off);

        assertLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY, "OA考勤同步：年假7.50小时");
        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_autoSyncOff_shouldNotRetryUnsyncedLeave() {
        saveOaConfig(false);
        OaUserConfig off = oaConfigService.loadByUserId(userId);
        saveLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);

        attendanceSyncService.syncUser(off);

        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_nothingPending_shouldNotSync() {
        givenAttendance(userId, NOV_23, "正常", "正常出勤", "08:33:13", "17:36:47");

        attendanceSyncService.syncUser(config);

        verifyNoInteractions(oaSyncService);
    }

    @Test
    void syncUser_leaveBackfilledWithAutoSync_shouldSyncJustThoseDaysAsOneRun() {
        givenAttendance(userId, NOV_23, "正常", "正常出勤", "08:33:13", "17:36:47");
        givenAttendance(userId, NOV_26, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        // 同周多天合并成一次同步，范围只有请假的两天（不碰同周其他天）
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_26, NOV_27)), any(Consumer.class));
    }

    // ===================== 跨周串行 =====================

    @Test
    void syncUser_leaveAcrossWeeks_shouldTriggerNextWeekAfterPreviousSyncFinishes() {
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_30, "正常", "年假7.50小时", null, null);
        stubSync(runningVo());

        attendanceSyncService.syncUser(config);

        // 上一批同步还在跑（同用户 OA 浏览器锁互斥）：此刻只能触发第一批
        ArgumentCaptor<LocalDate> firstWeek = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<Collection<LocalDate>> firstDates = datesCaptor();
        ArgumentCaptor<Consumer<Boolean>> afterFinish = callbackCaptor();
        verify(oaSyncService).startSync(eq(userId), firstWeek.capture(), eq(OaSyncTriggerType.AUTO),
                firstDates.capture(), afterFinish.capture());
        assertEquals(List.of(NOV_23), firstWeek.getAllValues());
        assertEquals(List.of(NOV_27), List.copyOf(firstDates.getValue()));

        afterFinish.getValue().accept(true);

        // 上一批结束后的回调里才触发第二批（captor 的值跨 verify 累加，第二轮换新的）
        ArgumentCaptor<LocalDate> allWeeks = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<Collection<LocalDate>> allDates = datesCaptor();
        verify(oaSyncService, times(2)).startSync(eq(userId), allWeeks.capture(), eq(OaSyncTriggerType.AUTO),
                allDates.capture(), any());
        assertEquals(List.of(NOV_23, NOV_30), allWeeks.getAllValues());
        assertEquals(List.of(NOV_27), List.copyOf(allDates.getAllValues().get(0)));
        assertEquals(List.of(NOV_30), List.copyOf(allDates.getAllValues().get(1)));
    }

    @Test
    void syncUser_oneWeekRejected_shouldStillTriggerNextWeek() {
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_30, "正常", "年假7.50小时", null, null);
        // 上周已过 OA 截止：属预期跳过，不能连带挡住本周
        doThrow(new BusinessException(ResultCode.OA_SYNC_DEADLINE_PASSED)).when(oaSyncService)
                .startSync(eq(userId), eq(NOV_23), any(), any(), any());
        doReturn(runningVo()).when(oaSyncService)
                .startSync(eq(userId), eq(NOV_30), any(), any(), any());

        attendanceSyncService.syncUser(config);

        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_27)), any());
        verify(oaSyncService).startSync(eq(userId), eq(NOV_30), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_30)), any());
    }

    @Test
    void syncUser_syncNotStartedForOneWeek_shouldTriggerNextWeekRightAway() {
        givenAttendance(userId, NOV_27, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, NOV_30, "正常", "年假7.50小时", null, null);
        // 无内容无需同步时同步入口同步返回（非运行中），不会有结束回调，下一周须立即接着触发
        OaSyncLogVO finished = new OaSyncLogVO();
        finished.setStatus(OaSyncStatus.SUCCESS.getCode());
        stubSync(finished);

        attendanceSyncService.syncUser(config);

        verify(oaSyncService, times(2)).startSync(eq(userId), any(), eq(OaSyncTriggerType.AUTO), any(), any());
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_27)), any());
        verify(oaSyncService).startSync(eq(userId), eq(NOV_30), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_30)), any());
    }

    // ===================== 手动「重新获取」 =====================

    @Test
    void refetchDay_absenceTurnedIntoLeaveAfterApproval_shouldRecognizeAndSync() {
        // 半天假待审批时 OA 记成缺勤（上下班卡都在）；审批通过后用户点「重新获取」
        givenAttendance(userId, NOV_25, "异常", "缺勤4.00小时", "08:33:15", "12:06:59");
        when(oaAttendanceClient.fetchDays(any(), any(), any(), eq(List.of(NOV_25)), anyBoolean()))
                .thenReturn(Map.of(NOV_25, new OaAttendanceClient.AttendanceRow(
                        NOV_25, "工作日", "08:33:15", "12:06:59", "正常", "病假4.00小时", true)));
        stubSync(runningVo());

        DailyAttendanceRecord record = attendanceSyncService.refetchDay(userId, NOV_25);

        assertEquals("病假4.00小时", record.getAttendanceStatus());
        assertLeave(NOV_25, LeaveType.SICK, LeavePeriod.PM, "OA考勤同步：病假4.00小时");
        verify(oaSyncService).startSync(eq(userId), eq(NOV_23), eq(OaSyncTriggerType.AUTO),
                eq(List.of(NOV_25)), any());
    }

    @Test
    void refetchDay_stillNotApproved_shouldNotCreateLeaveNorSync() {
        givenAttendance(userId, NOV_25, "异常", "缺勤4.00小时", "08:33:15", "12:06:59");
        when(oaAttendanceClient.fetchDays(any(), any(), any(), eq(List.of(NOV_25)), anyBoolean()))
                .thenReturn(Map.of(NOV_25, new OaAttendanceClient.AttendanceRow(
                        NOV_25, "工作日", "08:33:15", "12:06:59", "异常", "缺勤4.00小时", false)));

        attendanceSyncService.refetchDay(userId, NOV_25);

        assertNull(dailyLeaveService.getByDate(userId, NOV_25));
        verifyNoInteractions(oaSyncService);
    }

    // ===================== 走真实同步入口：交给浏览器执行器的计划与「已写入」标记 =====================

    @Test
    void syncUser_fullDayLeave_shouldHandLeaveRowsToOaExecutorAndMarkWrittenOnSuccess() {
        // 真实同步入口有「仅本周/上周」的时效限制，日期按真实时钟取上周四、周五
        LocalDate today = LocalDate.now();
        doReturn(today).when(attendanceSyncService).today();
        LocalDate lastMonday = today.with(DayOfWeek.MONDAY).minusDays(7);
        LocalDate thursday = lastMonday.plusDays(3);
        LocalDate friday = lastMonday.plusDays(4);
        givenAttendance(userId, thursday, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, friday, "正常", "年假7.50小时", null, null);

        attendanceSyncService.syncUser(config);

        ArgumentCaptor<OaContentBuilder.WeekPlan> plan = ArgumentCaptor.forClass(OaContentBuilder.WeekPlan.class);
        ArgumentCaptor<Consumer<Boolean>> onDone = callbackCaptor();
        verify(oaSyncExecutor).execute(anyLong(), eq(config.getOaBaseUrl()), eq(config.getUsername()),
                eq("oa-pass"), plan.capture(), anyBoolean(), onDone.capture());

        // 全天请假：1 行请假项目，日工时占比 1
        OaContentBuilder.WeekPlan handed = plan.getValue();
        assertEquals(List.of(thursday, friday), datesOf(handed));
        for (OaContentBuilder.DayFillPlan day : handed.days()) {
            assertEquals(1, day.rows().size());
            OaContentBuilder.FillRow row = day.rows().get(0);
            assertEquals(config.getLeaveProjectName(), row.projectName());
            assertTrue(row.leave());
            assertEquals(1.0, row.ratio());
        }
        assertEquals(List.of(leaveSnapshot(thursday, LeaveType.ANNUAL, LeavePeriod.FULL_DAY),
                        leaveSnapshot(friday, LeaveType.ANNUAL, LeavePeriod.FULL_DAY)),
                handed.leaveSnapshots());
        DateTimeFormatter shortDate = DateTimeFormatter.ofPattern("MM-dd");
        assertEquals("（仅" + shortDate.format(thursday) + "、" + shortDate.format(friday) + "）",
                handed.scopeLabel());

        // 同步日志：自动触发、运行中、归到上周
        OaSyncLogVO log = oaSyncService.getStatus(userId, thursday);
        assertNotNull(log);
        assertEquals(Integer.valueOf(OaSyncTriggerType.AUTO.getCode()), log.getTriggerType());
        assertEquals(Integer.valueOf(OaSyncStatus.RUNNING.getCode()), log.getStatus());
        assertEquals(lastMonday, log.getWeekStart());

        // 同步进行期间持有该用户的 OA 浏览器锁、请假仍是「未写入」；暂存成功后才释放锁并标记
        assertFalse(oaUserLockManager.tryLock(userId));
        assertNull(dailyLeaveService.getByDate(userId, thursday).getOaSyncedAt());
        onDone.getValue().accept(true);
        assertTrue(oaUserLockManager.tryLock(userId));
        oaUserLockManager.unlock(userId);
        assertNotNull(dailyLeaveService.getByDate(userId, thursday).getOaSyncedAt());
        assertNotNull(dailyLeaveService.getByDate(userId, friday).getOaSyncedAt());
    }

    @Test
    void syncUser_syncFailed_shouldNotMarkLeaveWritten() {
        LocalDate today = LocalDate.now();
        doReturn(today).when(attendanceSyncService).today();
        LocalDate thursday = today.with(DayOfWeek.MONDAY).minusDays(4);
        givenAttendance(userId, thursday, "正常", "年假7.50小时", null, null);

        attendanceSyncService.syncUser(config);

        ArgumentCaptor<Consumer<Boolean>> onDone = callbackCaptor();
        verify(oaSyncExecutor).execute(anyLong(), any(), any(), any(), any(), anyBoolean(), onDone.capture());

        // 没暂存成功：不标记，次日继续重试
        onDone.getValue().accept(false);
        assertNull(dailyLeaveService.getByDate(userId, thursday).getOaSyncedAt());
        assertTrue(oaUserLockManager.tryLock(userId), "失败也要释放用户锁");
        oaUserLockManager.unlock(userId);
    }

    @Test
    void syncUser_leaveEditedWhileSyncing_shouldNotMarkThatDayWritten() {
        LocalDate today = LocalDate.now();
        doReturn(today).when(attendanceSyncService).today();
        LocalDate lastMonday = today.with(DayOfWeek.MONDAY).minusDays(7);
        LocalDate thursday = lastMonday.plusDays(3);
        LocalDate friday = lastMonday.plusDays(4);
        givenAttendance(userId, thursday, "正常", "年假7.50小时", null, null);
        givenAttendance(userId, friday, "正常", "年假7.50小时", null, null);

        attendanceSyncService.syncUser(config);
        // 同步进行中（OA 里写的是全天年假），用户把周四改成了下午病假——这次改动触发的同步会被「同步中」挡掉
        saveLeave(thursday, LeaveType.SICK, LeavePeriod.PM);
        ArgumentCaptor<Consumer<Boolean>> onDone = callbackCaptor();
        verify(oaSyncExecutor).execute(anyLong(), any(), any(), any(), any(), anyBoolean(), onDone.capture());

        onDone.getValue().accept(true);

        // 周四内容对不上：不能标记成已写入（OA 里是旧值），留给次日重试；周五照常标记
        assertNull(dailyLeaveService.getByDate(userId, thursday).getOaSyncedAt());
        assertNotNull(dailyLeaveService.getByDate(userId, friday).getOaSyncedAt());
    }

    @Test
    void saveLeave_afterWrittenToOa_shouldMarkAsNotWrittenAgain() {
        saveLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        dailyLeaveService.markOaSynced(userId, List.of(leaveSnapshot(NOV_26, LeaveType.ANNUAL, LeavePeriod.FULL_DAY)));
        assertNotNull(dailyLeaveService.getByDate(userId, NOV_26).getOaSyncedAt());

        // 用户改了时段：必须重新视为未写入（updateById 默认跳过 null，这里专门盯置空是否真的落库）
        saveLeave(NOV_26, LeaveType.ANNUAL, LeavePeriod.AM);

        DailyLeaveRecord edited = dailyLeaveService.getByDate(userId, NOV_26);
        assertEquals(LeavePeriod.AM, LeavePeriod.of(edited.getPeriod()));
        assertNull(edited.getOaSyncedAt());
    }

    @Test
    void startSync_manualWholeWeek_shouldPlanWorkRowsAndLeaveRowsAndMarkThem() {
        LocalDate lastMonday = LocalDate.now().with(DayOfWeek.MONDAY).minusDays(7);
        LocalDate tuesday = lastMonday.plusDays(1);
        LocalDate thursday = lastMonday.plusDays(3);
        LocalDate friday = lastMonday.plusDays(4);
        saveLeave(thursday, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        saveLeave(friday, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);
        // 周二下午请了半天病假，上午照常上班并写了日报
        saveLeave(tuesday, LeaveType.SICK, LeavePeriod.PM);
        saveReport(tuesday, "处理异常工单");

        // 周栏「同步OA」按钮走的入口：整周重填
        oaSyncService.startSync(userId, lastMonday, OaSyncTriggerType.MANUAL, null, null);

        ArgumentCaptor<OaContentBuilder.WeekPlan> plan = ArgumentCaptor.forClass(OaContentBuilder.WeekPlan.class);
        ArgumentCaptor<Consumer<Boolean>> onDone = callbackCaptor();
        verify(oaSyncExecutor).execute(anyLong(), any(), any(), any(), plan.capture(), anyBoolean(), onDone.capture());
        OaContentBuilder.WeekPlan handed = plan.getValue();
        assertEquals(List.of(tuesday, thursday, friday), datesOf(handed));

        // 下午假：请假行 0.53 + 工作行 0.47，合计 1
        List<OaContentBuilder.FillRow> tuesdayRows = handed.days().get(0).rows();
        assertEquals(2, tuesdayRows.size());
        assertRow(tuesdayRows.get(0), config.getLeaveProjectName(), true, "", 0.53);
        assertRow(tuesdayRows.get(1), config.getDevProjectName(), false, "1、处理异常工单，进度100%", 0.47);
        // 全天假：请假行占比 1
        assertRow(handed.days().get(1).rows().get(0), config.getLeaveProjectName(), true, "", 1.0);
        assertRow(handed.days().get(2).rows().get(0), config.getLeaveProjectName(), true, "", 1.0);
        assertNull(handed.onlyDates());
        assertEquals("（整周）", handed.scopeLabel());

        OaSyncLogVO log = oaSyncService.getStatus(userId, lastMonday);
        assertEquals(Integer.valueOf(OaSyncTriggerType.MANUAL.getCode()), log.getTriggerType());

        onDone.getValue().accept(true);

        // 手动整周同步成功，同样把三天请假标记为已写入
        assertNotNull(dailyLeaveService.getByDate(userId, tuesday).getOaSyncedAt());
        assertNotNull(dailyLeaveService.getByDate(userId, thursday).getOaSyncedAt());
        assertNotNull(dailyLeaveService.getByDate(userId, friday).getOaSyncedAt());
    }

    @Test
    void startSync_leaveOnlyOnWeekend_shouldFinishWithoutTouchingOa() {
        // 上周六：OA 工时表单没有这一行，同步入口应同步返回「无需同步」，不开浏览器也不标记
        LocalDate lastSaturday = LocalDate.now().with(DayOfWeek.MONDAY).minusDays(2);
        saveLeave(lastSaturday, LeaveType.ANNUAL, LeavePeriod.FULL_DAY);

        OaSyncLogVO vo = oaSyncService.startSync(userId, lastSaturday, OaSyncTriggerType.MANUAL,
                List.of(lastSaturday), null);

        assertEquals(Integer.valueOf(OaSyncStatus.SUCCESS.getCode()), vo.getStatus());
        verifyNoInteractions(oaSyncExecutor);
        assertNull(dailyLeaveService.getByDate(userId, lastSaturday).getOaSyncedAt());
    }

    // ===================== 周栏提醒：失败日志不能冲掉截止时间 =====================

    @Test
    void getStatus_latestLogFailedBeforeReadingForm_shouldCarryDeadlineFromEarlierLog() {
        LocalDateTime deadline = LocalDateTime.of(2026, 12, 4, 23, 59);
        insertSyncLog(OaSyncStatus.SUCCESS, LocalDateTime.of(2026, 12, 1, 9, 0), deadline);
        insertSyncLog(OaSyncStatus.FAILED, LocalDateTime.of(2026, 12, 1, 10, 0), null);

        OaSyncLogVO latest = oaSyncService.getStatus(userId, NOV_25);

        // 最新一条是失败（请假还在等审批），但该周的截止时间要知道，提醒才不会消失
        assertEquals(Integer.valueOf(OaSyncStatus.FAILED.getCode()), latest.getStatus());
        assertEquals(deadline, latest.getDeadline());
        assertEquals(Boolean.FALSE, latest.getOaSubmitted());
    }

    @Test
    void getStatus_neverReadDeadline_shouldStayNull() {
        insertSyncLog(OaSyncStatus.FAILED, LocalDateTime.of(2026, 12, 1, 10, 0), null);

        OaSyncLogVO latest = oaSyncService.getStatus(userId, NOV_25);

        assertNull(latest.getDeadline());
    }

    // ===================== 辅助 =====================

    private void saveOaConfig(boolean autoSync) {
        OaConfigSaveReq req = new OaConfigSaveReq();
        req.setOaBaseUrl("https://oa.example.com/seeyon");
        req.setUsername("oa-user");
        req.setPassword("oa-pass");
        req.setDevProjectName("中台底座（三期）");
        req.setLeaveProjectName("请假-产研中心中台事业群中台架构研发部");
        req.setAutoSync(autoSync);
        oaConfigService.save(req);
    }

    private void givenAttendance(Long owner, LocalDate date, String result, String status,
                                 String clockIn, String clockOut) {
        DailyAttendanceRecord record = new DailyAttendanceRecord();
        record.setUserId(owner);
        record.setWorkDate(date);
        record.setDateType("工作日");
        record.setClockIn(clockIn);
        record.setClockOut(clockOut);
        record.setAttendanceResult(result);
        record.setAttendanceStatus(status);
        record.setOnLeave(clockIn == null);
        dailyAttendanceService.upsert(record);
    }

    /** 当前用户在请假弹窗里保存（用户入口，会发布变更事件；测试事务回滚，监听器不会被触发） */
    private void saveLeave(LocalDate date, LeaveType type, LeavePeriod period) {
        DailyLeaveSaveReq req = new DailyLeaveSaveReq();
        req.setLeaveType(type.getCode());
        req.setPeriod(period.getCode());
        dailyLeaveService.save(date, req);
    }

    private void saveLeave(Long owner, LocalDate date, LeaveType type, LeavePeriod period) {
        DailyLeaveSaveReq req = new DailyLeaveSaveReq();
        req.setLeaveType(type.getCode());
        req.setPeriod(period.getCode());
        dailyLeaveService.save(owner, date, req);
    }

    private void saveReport(LocalDate date, String content) {
        DailyReportItemReq item = new DailyReportItemReq();
        item.setContent(content);
        item.setProgress(100);
        DailyReportSaveReq req = new DailyReportSaveReq();
        req.setItems(List.of(item));
        dailyReportService.save(date, req);
    }

    private void insertSyncLog(OaSyncStatus status, LocalDateTime startTime, LocalDateTime deadline) {
        OaSyncLog row = new OaSyncLog();
        row.setUserId(userId);
        row.setWeekStart(NOV_23);
        row.setTriggerType(OaSyncTriggerType.AUTO.getCode());
        row.setStatus(status.getCode());
        row.setStep("测试日志");
        row.setDeadline(deadline);
        row.setOaSubmitted(false);
        row.setStartTime(startTime);
        row.setEndTime(startTime.plusMinutes(1));
        oaSyncLogMapper.insert(row);
    }

    private void assertLeave(LocalDate date, LeaveType type, LeavePeriod period, String reason) {
        DailyLeaveRecord leave = dailyLeaveService.getByDate(userId, date);
        assertNotNull(leave, "应有 " + date + " 的请假记录");
        assertEquals(type, LeaveType.of(leave.getLeaveType()));
        assertEquals(period, LeavePeriod.of(leave.getPeriod()));
        assertEquals(reason, leave.getReason());
    }

    private static DailyLeaveService.LeaveSnapshot leaveSnapshot(LocalDate date, LeaveType type, LeavePeriod period) {
        return new DailyLeaveService.LeaveSnapshot(date, type.getCode(), period.getCode());
    }

    /** 本次运行真正去 OA 重查的日期 */
    private List<LocalDate> fetchedDates() {
        return fetchedDatesCaptor().getValue();
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<List<LocalDate>> fetchedDatesCaptor() {
        ArgumentCaptor<List<LocalDate>> dates = ArgumentCaptor.forClass((Class<List<LocalDate>>) (Class<?>) List.class);
        verify(oaAttendanceClient).fetchDays(any(), any(), any(), dates.capture(), anyBoolean());
        return dates;
    }

    /** 桩掉同步入口：返回「运行中」= 已异步提交，结束时会回调 */
    private void stubSync(OaSyncLogVO vo) {
        doReturn(vo).when(oaSyncService).startSync(anyLong(), any(), any(), any(), any());
    }

    private static OaSyncLogVO runningVo() {
        OaSyncLogVO vo = new OaSyncLogVO();
        vo.setStatus(OaSyncStatus.RUNNING.getCode());
        return vo;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<LocalDate>> datesCaptor() {
        return ArgumentCaptor.forClass((Class<Collection<LocalDate>>) (Class<?>) Collection.class);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Consumer<Boolean>> callbackCaptor() {
        return ArgumentCaptor.forClass((Class<Consumer<Boolean>>) (Class<?>) Consumer.class);
    }

    private static List<LocalDate> datesOf(OaContentBuilder.WeekPlan plan) {
        return plan.days().stream().map(OaContentBuilder.DayFillPlan::date).toList();
    }

    private static void assertRow(OaContentBuilder.FillRow row, String projectName, boolean leave,
                                  String content, double ratio) {
        assertEquals(projectName, row.projectName());
        assertEquals(leave, row.leave());
        assertEquals(content, row.content());
        assertEquals(ratio, row.ratio());
    }
}
