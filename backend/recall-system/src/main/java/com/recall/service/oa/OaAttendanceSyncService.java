package com.recall.service.oa;

import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.common.util.AesCipher;
import com.recall.dto.daily.DailyLeaveSaveReq;
import com.recall.entity.daily.DailyAttendanceRecord;
import com.recall.entity.daily.DailyLeaveRecord;
import com.recall.entity.oa.OaUserConfig;
import com.recall.enums.OaSyncStatus;
import com.recall.enums.OaSyncTriggerType;
import com.recall.enums.SystemTaskKey;
import com.recall.service.daily.DailyAttendanceService;
import com.recall.service.daily.DailyLeaveService;
import com.recall.service.oa.browser.OaAttendanceClient;
import com.recall.service.oa.browser.OaUserLockManager;
import com.recall.service.systemtask.SystemTaskLogSupport;
import com.recall.vo.oa.OaSyncLogVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;


/**
 * OA 考勤打卡记录定时抓取服务。
 * <p>
 * OA 打卡数据非实时（第二天才完整），每天早上抓取前一天；
 * 扫描范围为最近 31 天（滚动窗口跨月：月初自动补扫上月缺口，
 * 修复旧「当月1日~昨天」范围导致每月最后一天永远漏抓的缝隙）。
 * 休息日不入库（补班日 OA 会产生打卡记录，自然保留）。
 * 全部用户串行处理，每个用户抓取前抢 {@link OaUserLockManager} 锁
 * （与工时同步互斥，防 OA 单点登录互踢）。
 * <p>
 * 请假的审批在 OA，未必赶得上次日早上，所以对请假是「持续跟进」而不是只看一次：
 * <ul>
 *   <li>识别：解析考勤出勤状态，把 OA 请假写入请假记录表（手动已录的天跳过，不覆盖）；
 *       出勤异常且没有请假的日期每天重查，审批通过、OA 改成请假后才能识别。</li>
 *   <li>同步：尚未成功写入 OA 工时的请假每天重试——请假当天没有日报保存这一触发源，
 *       不补这一步 OA 周报的请假行就没人填。</li>
 * </ul>
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaAttendanceSyncService {

    private final OaConfigService oaConfigService;
    private final DailyAttendanceService dailyAttendanceService;
    private final DailyLeaveService dailyLeaveService;
    private final OaAttendanceClient oaAttendanceClient;
    private final OaUserLockManager oaUserLockManager;
    private final OaSyncService oaSyncService;
    private final SystemTaskLogSupport logSupport;
    private final com.recall.service.holiday.HolidayService holidayService;

    @Value("${recall.system-tasks.owner-user-id:140}")
    private Long systemTaskOwnerId;

    /** 请假审批可能晚于次日：出勤异常且没有请假的考勤、尚未写入 OA 的请假，都在这么多天内每天跟进 */
    private static final int LEAVE_FOLLOW_UP_DAYS = 14;

    @Value("${recall.oa.debug-headless:true}")
    private boolean headless;

    @Value("${recall.oa.crypto-key}")
    private String cryptoKey;

    /**
     * 每日 08:00（Asia/Shanghai）抓取：补抓最近 31 天内缺失的考勤记录，跟进审批未结的请假并同步到 OA。
     */
    @Scheduled(cron = "${recall.oa.attendance.cron:0 0 8 * * ?}", zone = "Asia/Shanghai")
    public void scheduledFetch() {
        // 只在工作日执行：周末/法定节假日跳过（补班日按工作日）
        if (holidayService.isRestDay(today())) {
            return;
        }
        logSupport.runAuto(SystemTaskKey.OA_ATTENDANCE, systemTaskOwnerId, () -> {
            log.info("OA 考勤定时抓取开始");
            int handled = syncAll();
            return "处理用户数 " + handled;
        });
    }

    /**
     * 抓取全部 OA 配置用户的考勤记录，跟进请假并同步到 OA（定时入口与手动触发共用）。
     *
     * @return 处理的用户数
     */
    public int syncAll() {
        List<OaUserConfig> configs = oaConfigService.listAll();
        int handled = 0;
        for (OaUserConfig config : configs) {
            try {
                if (syncUser(config)) {
                    handled++;
                }
            } catch (Exception e) {
                log.warn("OA 考勤抓取失败: userId={}, err={}", config.getUserId(), e.getMessage());
            }
        }
        log.info("OA 考勤抓取结束: 处理用户数={}", handled);
        return handled;
    }

    /**
     * 抓取单个用户缺失的考勤记录，跟进请假并同步到 OA（定时入口，按用户调用）。
     * <p>
     * 抓取范围 = 最近 31 天（不含今天）内缺失的日期 + 近 {@link #LEAVE_FOLLOW_UP_DAYS} 天内审批可能还没结的日期，
     * 同一浏览器会话里一起抓。滚动窗口跨月：月初时上月整月仍在窗口内，缺口（含上月最后一天）自然补齐。
     * 休息日不入库（补班日 OA 会产生打卡记录，自然保留）。
     * <p>
     * 请假审批未必赶得上次日 08:00，所以这里不是「只看一次」：
     * <ul>
     *   <li>考勤：出勤异常且平台没有请假的日期每天重查，OA 审批通过、把那天改成请假后才能识别；</li>
     *   <li>OA 同步：尚未成功写入 OA 的请假每天重试，直到成功。</li>
     * </ul>
     *
     * @return true=已处理（未与其他浏览器任务冲突）
     */
    public boolean syncUser(OaUserConfig config) {
        Long userId = config.getUserId();
        LocalDate today = today();
        // 候选范围：最近 31 天（不含今天，今天数据未生成完）
        List<LocalDate> candidates = today.minusDays(31).datesUntil(today).toList();
        // 真正要抓的：平台缺记录的日期 + 审批未结、需要刷新的日期
        List<LocalDate> toFetch = Stream.concat(
                        dailyAttendanceService.findMissingDates(userId, candidates).stream(),
                        unsettledLeaveDates(userId, today).stream())
                .distinct().sorted().toList();
        if (!oaUserLockManager.tryLock(userId)) {
            log.info("OA 考勤抓取跳过（浏览器被其他任务占用）: userId={}", userId);
            return false;
        }
        try {
            if (!toFetch.isEmpty()) {
                String password = AesCipher.decrypt(config.getPasswordCipher(), cryptoKey);
                // 就近到远，同一浏览器会话内逐日筛选读取
                var rows = oaAttendanceClient.fetchDays(config.getOaBaseUrl(), config.getUsername(),
                        password, toFetch, headless);
                for (LocalDate date : toFetch) {
                    OaAttendanceClient.AttendanceRow r = rows.get(date);
                    if (r == null) {
                        log.info("OA 无该日考勤数据（下次再补抓）: userId={}, date={}", userId, date);
                        continue;
                    }
                    // 休息日不入库；补班日 OA 会产生打卡记录（有上班卡），自然保留
                    if ("休息日".equals(r.dateType()) && (r.clockIn() == null || r.clockIn().isBlank())) {
                        log.info("休息日无打卡，跳过入库: userId={}, date={}", userId, date);
                        continue;
                    }
                    DailyAttendanceRecord record = new DailyAttendanceRecord();
                    record.setUserId(userId);
                    record.setWorkDate(r.workDate());
                    record.setDateType(emptyToNull(r.dateType()));
                    record.setClockIn(emptyToNull(r.clockIn()));
                    record.setClockOut(emptyToNull(r.clockOut()));
                    record.setAttendanceResult(emptyToNull(r.attendanceResult()));
                    record.setAttendanceStatus(emptyToNull(r.attendanceStatus()));
                    record.setOnLeave(r.onLeave());
                    dailyAttendanceService.upsert(record);
                    log.info("OA 考勤记录入库: userId={}, date={}, in={}, status={}",
                            userId, date, r.clockIn(), r.attendanceStatus());
                }
            }
        } finally {
            oaUserLockManager.unlock(userId);
        }
        // 补录与触发同步都只依赖库内数据，放在锁外：同步需抢同一把用户锁，锁内触发必被拒
        backfillLeavesFromAttendance(userId, candidates);
        autoSyncLeaves(config, today);
        return true;
    }

    /** 当前日期（Asia/Shanghai，与考勤抓取 cron 同时区）；单列便于测试固定「今天」 */
    LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Shanghai"));
    }

    /**
     * 强制重抓指定日期的考勤记录（日报页异常考勤的「重新获取」入口）。
     * <p>
     * 与定时补抓不同：不跳过平台已有记录，抓到即覆盖 upsert（用于 OA 修正考勤后刷新平台侧）。
     *
     * @return 更新后的考勤记录
     */
    public DailyAttendanceRecord refetchDay(Long userId, LocalDate date) {
        OaUserConfig config = oaConfigService.loadByUserId(userId);
        if (config == null || config.getUsername() == null || config.getUsername().isBlank()) {
            throw new BusinessException(ResultCode.PARAM_VALIDATE_FAILED, "尚未配置 OA 对接，请先在系统设置中维护");
        }
        if (!oaUserLockManager.tryLock(userId)) {
            throw new BusinessException(ResultCode.OA_SYNC_RUNNING);
        }
        DailyAttendanceRecord record;
        try {
            String password = AesCipher.decrypt(config.getPasswordCipher(), cryptoKey);
            var rows = oaAttendanceClient.fetchDays(config.getOaBaseUrl(), config.getUsername(),
                    password, List.of(date), headless);
            OaAttendanceClient.AttendanceRow r = rows.get(date);
            if (r == null) {
                throw new BusinessException(ResultCode.OA_SYNC_FAILED, "OA 暂无该日考勤数据，请稍后再试");
            }
            if ("休息日".equals(r.dateType()) && (r.clockIn() == null || r.clockIn().isBlank())) {
                throw new BusinessException(ResultCode.OA_SYNC_FAILED, "OA 该日为休息日且无打卡记录，无需入库");
            }
            record = new DailyAttendanceRecord();
            record.setUserId(userId);
            record.setWorkDate(r.workDate());
            record.setDateType(emptyToNull(r.dateType()));
            record.setClockIn(emptyToNull(r.clockIn()));
            record.setClockOut(emptyToNull(r.clockOut()));
            record.setAttendanceResult(emptyToNull(r.attendanceResult()));
            record.setAttendanceStatus(emptyToNull(r.attendanceStatus()));
            record.setOnLeave(r.onLeave());
            dailyAttendanceService.upsert(record);
            log.info("OA 考勤强制重抓入库: userId={}, date={}, in={}, status={}",
                    userId, date, r.clockIn(), r.attendanceStatus());
        } finally {
            oaUserLockManager.unlock(userId);
        }
        // 补录该日请假，并把尚未写入 OA 的请假同步过去（锁外，原因见 syncUser）
        backfillLeavesFromAttendance(userId, List.of(date));
        autoSyncLeaves(config, today());
        return record;
    }

    /** OA 出勤状态中的请假模式（如 病假4.00小时/育儿假3.50小时） */
    private static final java.util.regex.Pattern LEAVE_STATUS_PATTERN =
            java.util.regex.Pattern.compile("(病假|年假|事假|育儿假|产假|陪产假|婚假|丧假|调休)([0-9]+(?:\\.[0-9]+)?)?小时");

    /**
     * 解析考勤出勤状态，把 OA 请假自动写入请假记录表。
     * <p>
     * 检查范围与考勤抓取同为一个滚动窗口：停机期间积压、跨月后才抓到的考勤也能补上请假
     * （旧范围取「当月 1 日~昨天」，每月 1 日起止颠倒、上月末的请假永远不会补录）。
     * <p>
     * 类型映射：病假/年假/事假/育儿假一一对应，其余（产假/婚假等）按事假兜底；
     * 时段推断：全天级别（≥6小时）算全天，中午前离开算下午假，中午后到岗算上午假
     * （时段决定 OA 工时占比：全天 1、上午假 0.47、下午假 0.53）；
     * 该天已有请假记录（含手动录入）则跳过，绝不覆盖。
     *
     * @param userId 用户
     * @param dates  待检查的考勤日期（其中无考勤记录的日期自然跳过）
     */
    private void backfillLeavesFromAttendance(Long userId, Collection<LocalDate> dates) {
        Map<LocalDate, DailyAttendanceRecord> attendance =
                new TreeMap<>(dailyAttendanceService.mapByDates(userId, dates));
        if (attendance.isEmpty()) {
            return;
        }
        Map<LocalDate, DailyLeaveRecord> leaves = dailyLeaveService.mapByDates(userId, attendance.keySet());
        for (DailyAttendanceRecord record : attendance.values()) {
            LocalDate date = record.getWorkDate();
            String status = record.getAttendanceStatus();
            if (status == null || leaves.containsKey(date)) {
                continue;
            }
            java.util.regex.Matcher m = LEAVE_STATUS_PATTERN.matcher(status);
            if (!m.find()) {
                continue;
            }
            String typeText = m.group(1);
            double hours = m.group(2) != null ? Double.parseDouble(m.group(2)) : 4.0;
            int leaveType = switch (typeText) {
                case "病假" -> 1;
                case "年假" -> 2;
                case "育儿假" -> 4;
                default -> 3;
            };
            int period;
            if (hours >= 6) {
                period = 1;
            } else if (record.getClockOut() != null && record.getClockOut().compareTo("13:00:00") < 0) {
                period = 3;
            } else if (record.getClockIn() != null && record.getClockIn().compareTo("12:00:00") >= 0) {
                period = 2;
            } else {
                period = 3;
            }
            DailyLeaveSaveReq req = new DailyLeaveSaveReq();
            req.setLeaveType(leaveType);
            req.setPeriod(period);
            req.setReason("OA考勤同步：" + status.trim());
            dailyLeaveService.save(userId, date, req);
            log.info("OA 请假自动入库: userId={}, date={}, type={}, period={}, status={}",
                    userId, date, leaveType, period, status.trim());
        }
    }

    /**
     * 找出「审批可能还没完成」的考勤日期：近 {@link #LEAVE_FOLLOW_UP_DAYS} 天内已入库、出勤不正常、
     * 且平台没有请假记录的日期。
     * <p>
     * 请假在 OA 审批通过之前，考勤先记成缺勤、早退等异常；平台已入库的考勤不会自己更新，
     * 不重查的话审批通过后 OA 把那天改成请假，平台也看不到。这些天每天重查一次，
     * 直到出勤状态已是请假（由 {@link #backfillLeavesFromAttendance} 接手）或恢复正常。
     * 判定故意不按具体文案（缺勤/早退/…）枚举：OA 对待审批请假的措辞不确定，宁可多查几天。
     *
     * @param userId 用户
     * @param today  今天（不含）
     * @return 需要重查的日期（升序）
     */
    private List<LocalDate> unsettledLeaveDates(Long userId, LocalDate today) {
        List<LocalDate> window = today.minusDays(LEAVE_FOLLOW_UP_DAYS).datesUntil(today).toList();
        Map<LocalDate, DailyAttendanceRecord> attendance =
                new TreeMap<>(dailyAttendanceService.mapByDates(userId, window));
        if (attendance.isEmpty()) {
            return List.of();
        }
        Set<LocalDate> leaveDates = dailyLeaveService.mapByDates(userId, attendance.keySet()).keySet();
        List<LocalDate> unsettled = new ArrayList<>();
        for (DailyAttendanceRecord record : attendance.values()) {
            String status = record.getAttendanceStatus();
            boolean leaveKnown = leaveDates.contains(record.getWorkDate())
                    || (status != null && LEAVE_STATUS_PATTERN.matcher(status).find());
            boolean normalAttendance = "正常".equals(record.getAttendanceResult())
                    && status != null && status.startsWith("正常出勤");
            if (!leaveKnown && !normalAttendance) {
                unsettled.add(record.getWorkDate());
            }
        }
        return unsettled;
    }

    /**
     * 把尚未成功写入 OA 工时的请假同步过去（auto_sync 开启时），让 OA 周报的请假行最终一定被填上。
     * <p>
     * 待同步 = 近 {@link #LEAVE_FOLLOW_UP_DAYS} 天内「未写入 OA」的请假，三种情况都在其中：
     * 本次新识别的、审批还没通过所以之前没同步成功的、上次同步失败的。每天调用一次即每天重试一次，
     * 同步成功后会打上标记不再重试。
     * <p>
     * 必须在释放 OA 用户锁之后调用（同步自身要抢该锁）。同步以周为单位定位 OA 协同：
     * 同周多天合并为一次同步且只填这些天；跨周的多批串行触发——同用户 OA 浏览器锁互斥，
     * 上一批同步结束后再触发下一批。更早的周 OA 已不能再同步，由同步入口的时效校验挡掉。
     *
     * @param config 用户的 OA 配置（取 auto_sync）
     * @param today  今天（含）
     */
    private void autoSyncLeaves(OaUserConfig config, LocalDate today) {
        if (!Boolean.TRUE.equals(config.getAutoSync())) {
            return;
        }
        // OA 工时表单只有周一~周五有行，周末的请假只留在平台
        List<LocalDate> dates = dailyLeaveService
                .listOaSyncPending(config.getUserId(), today.minusDays(LEAVE_FOLLOW_UP_DAYS), today).stream()
                .filter(d -> d.getDayOfWeek().getValue() <= DayOfWeek.FRIDAY.getValue())
                .toList();
        if (dates.isEmpty()) {
            return;
        }
        List<Map.Entry<LocalDate, List<LocalDate>>> weeks = dates.stream()
                .collect(Collectors.groupingBy(d -> d.with(DayOfWeek.MONDAY), TreeMap::new, Collectors.toList()))
                .entrySet().stream().toList();
        triggerLeaveSyncs(config, weeks, 0);
    }

    /**
     * 按周依次触发同步：第 index 周的同步结束后（或无需/无法同步时）接着触发下一周。
     *
     * @param config 用户的 OA 配置
     * @param weeks  按周起始升序的待同步日期
     * @param index  本次触发的周下标
     */
    private void triggerLeaveSyncs(OaUserConfig config, List<Map.Entry<LocalDate, List<LocalDate>>> weeks, int index) {
        if (index >= weeks.size()) {
            return;
        }
        Map.Entry<LocalDate, List<LocalDate>> week = weeks.get(index);
        Consumer<Boolean> next = synced -> triggerLeaveSyncs(config, weeks, index + 1);
        try {
            OaSyncLogVO vo = oaSyncService.startSync(config.getUserId(), week.getKey(),
                    OaSyncTriggerType.AUTO, week.getValue(), next);
            // 返回非「运行中」= 无内容无需同步，未进入异步任务（不会有结束回调），直接接着下一周
            if (vo == null || !Integer.valueOf(OaSyncStatus.RUNNING.getCode()).equals(vo.getStatus())) {
                next.accept(false);
            }
        } catch (BusinessException e) {
            // 该周已在 OA 提交/已过截止/超出可同步范围等属预期跳过：请假记录已入库，周栏手动同步仍可用
            log.info("请假同步未触发: userId={}, dates={}, reason={}",
                    config.getUserId(), week.getValue(), e.getMessage());
            next.accept(false);
        } catch (RuntimeException e) {
            // 触发同步是考勤抓取后的附带动作，失败不能影响已完成的考勤抓取
            log.warn("请假同步触发异常: userId={}, dates={}", config.getUserId(), week.getValue(), e);
            next.accept(false);
        }
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
