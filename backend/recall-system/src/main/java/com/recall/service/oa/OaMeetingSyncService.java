package com.recall.service.oa;

import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.common.util.AesCipher;
import com.recall.dto.todo.TodoCreateReq;
import com.recall.entity.category.Category;
import com.recall.entity.oa.OaMeeting;
import com.recall.entity.oa.OaUserConfig;
import com.recall.entity.todo.Todo;
import com.recall.enums.Priority;
import com.recall.enums.SystemTaskKey;
import com.recall.service.category.CategoryService;
import com.recall.service.oa.browser.OaMeetingClient;
import com.recall.service.oa.browser.OaUserLockManager;
import com.recall.service.todo.TodoService;
import com.recall.service.systemtask.SystemTaskLogSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OA 待开会议同步 Service。
 * <p>
 * 会议在 OA 门户「待办工作」里，每天 08:10（考勤 08:00 之后，避免同账号并发登录互踢）抓一次，
 * 页面也可手动刷新。抓取期间持有用户级 OA 浏览器锁，与工时同步、考勤抓取互斥。
 * 会议开完会从 OA 待办消失，平台保留记录，不会因为抓不到而删除。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaMeetingSyncService {

    private final OaConfigService oaConfigService;
    private final OaMeetingService oaMeetingService;
    private final OaMeetingClient oaMeetingClient;
    private final OaUserLockManager oaUserLockManager;
    private final CategoryService categoryService;
    private final TodoService todoService;
    private final OaMeetingMinutesLinkService minutesLinkService;
    private final SystemTaskLogSupport logSupport;
    private final com.recall.service.holiday.HolidayService holidayService;

    @Value("${recall.system-tasks.owner-user-id:140}")
    private Long systemTaskOwnerId;

    /** 会议待办归到这个分类（用户库里配置好的「会议事项」） */
    private static final String MEETING_CATEGORY_NAME = "会议事项";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    @Value("${recall.oa.debug-headless:true}")
    private boolean headless;

    @Value("${recall.oa.crypto-key}")
    private String cryptoKey;

    /**
     * 每日 08:10（Asia/Shanghai）抓取全部用户的待开会议。
     */
    @Scheduled(cron = "${recall.oa.meetings.cron:0 10 8 * * ?}", zone = "Asia/Shanghai")
    public void scheduledSync() {
        // 只在工作日执行：周末/法定节假日跳过（补班日按工作日）
        if (holidayService.isRestDay(LocalDate.now())) {
            return;
        }
        logSupport.runAuto(SystemTaskKey.OA_MEETINGS, systemTaskOwnerId, () -> {
            log.info("OA 待开会议定时抓取开始");
            int handled = 0;
            for (OaUserConfig config : oaConfigService.listAll()) {
                try {
                    syncUser(config);
                    handled++;
                } catch (BusinessException e) {
                    // 浏览器被占用、配置不全等属预期情况，跳过该用户
                    log.info("OA 待开会议跳过: userId={}, reason={}", config.getUserId(), e.getMessage());
                } catch (Exception e) {
                    log.warn("OA 待开会议抓取失败: userId={}, err={}", config.getUserId(), e.getMessage());
                }
            }
            log.info("OA 待开会议定时抓取结束: 处理用户数={}", handled);
            return "处理用户数 " + handled;
        });
    }

    /**
     * 抓取当前用户的待开会议（页面「从OA刷新」入口）。
     *
     * @return 本次写入的会议条数
     */
    public int syncCurrentUser() {
        Long userId = UserContextHolder.requireUserId();
        OaUserConfig config = oaConfigService.loadByUserId(userId);
        if (config == null || config.getUsername() == null || config.getUsername().isBlank()) {
            throw new BusinessException(ResultCode.OA_CONFIG_INCOMPLETE);
        }
        return syncUser(config);
    }

    /**
     * 抓取指定用户的待开会议并入库（覆盖式更新）。
     *
     * @param config 用户的 OA 配置
     * @return 本次写入的会议条数
     */
    public int syncUser(OaUserConfig config) {
        Long userId = config.getUserId();
        if (!oaUserLockManager.tryLock(userId)) {
            throw new BusinessException(ResultCode.OA_SYNC_RUNNING, "OA 正在同步工时或考勤，请稍后再试");
        }
        try {
            String password = AesCipher.decrypt(config.getPasswordCipher(), cryptoKey);
            OaMeetingClient.FetchResult fetched = oaMeetingClient.fetchMeetings(
                    config.getOaBaseUrl(), config.getUsername(), password, headless);
            List<OaMeetingClient.MeetingRow> rows = fetched.meetings();
            if (rows.isEmpty() && fetched.candidates() > 0) {
                // 有待办但一条都没读出来：多半是详情页打不开，不能当成「会议全取消了」
                throw new BusinessException(ResultCode.OA_SYNC_FAILED,
                        "识别到 " + fetched.candidates() + " 场会议，但详情页打不开，请查看后端日志");
            }
            List<OaMeetingService.MeetingData> data = rows.stream()
                    .map(r -> new OaMeetingService.MeetingData(r.oaKey(), r.title(), r.startTime(), r.endTime(),
                            r.location(), r.organizer(), r.host(), r.recorder(), r.attendees(),
                            r.category(), r.content(), r.docUrl(), r.oaUrl()))
                    .toList();
            int count = oaMeetingService.upsertAll(userId, data);
            // OA 待办里已经没有、且尚未开始的会议 = 在 OA 取消
            Set<String> presentKeys = data.stream().map(OaMeetingService.MeetingData::oaKey)
                    .collect(Collectors.toSet());
            oaMeetingService.markCancelledMissing(userId, presentKeys, LocalDateTime.now());
            generateTodayTodos(userId);
            autoLinkMinutes(userId, data);
            log.info("OA 待开会议抓取完成: userId={}, count={}, candidates={}",
                    userId, count, fetched.candidates());
            return count;
        } finally {
            oaUserLockManager.unlock(userId);
        }
    }

    /**
     * 给今天要开的会生成待办（放在「会议事项」分类下，标题=会议主题，备注=时间/地点/发起人）。
     * <p>
     * 同一天同名待办已存在时直接复用并绑定，不会重复生成；会议取消时自动生成的待办会被清理。
     * 待办生成只是附带动作，失败只记日志，不影响会议同步结果。
     *
     * @param userId 用户
     */
    private void generateTodayTodos(Long userId) {
        LocalDate today = LocalDate.now();
        List<OaMeeting> candidates = oaMeetingService.listTodoCandidates(
                userId, LocalDateTime.now(), today.plusDays(1).atStartOfDay());
        if (candidates.isEmpty()) {
            return;
        }
        Category category = categoryService.findByName(userId, MEETING_CATEGORY_NAME);
        if (category == null) {
            log.warn("未找到「{}」分类，跳过会议待办生成: userId={}", MEETING_CATEGORY_NAME, userId);
            return;
        }
        int created = 0;
        for (OaMeeting meeting : candidates) {
            try {
                String title = truncate(meeting.getTitle(), 100);
                Todo existing = todoService.findTodayByTitle(userId, title);
                Long todoId;
                if (existing != null) {
                    todoId = existing.getId();
                } else {
                    TodoCreateReq req = new TodoCreateReq();
                    req.setTitle(title);
                    req.setNote(buildMeetingNote(meeting));
                    req.setCategoryId(category.getId());
                    req.setPriority(Priority.MEDIUM);
                    todoId = todoService.createForUser(userId, req).getId();
                    created++;
                }
                oaMeetingService.bindTodo(meeting.getId(), todoId);
            } catch (Exception e) {
                log.warn("会议自动生成待办失败: userId={}, meetingId={}, err={}",
                        userId, meeting.getId(), e.getMessage());
            }
        }
        if (created > 0) {
            log.info("会议自动生成待办: userId={}, count={}", userId, created);
        }
    }

    /** 同步后把已存在的、当天尚未关联的会议纪要补挂到会议（纪要先于会议入库的场景） */
    private void autoLinkMinutes(Long userId, List<OaMeetingService.MeetingData> data) {
        try {
            data.stream()
                    .map(OaMeetingService.MeetingData::startTime)
                    .filter(Objects::nonNull)
                    .map(LocalDateTime::toLocalDate)
                    .distinct()
                    .forEach(date -> minutesLinkService.autoLink(userId, date));
        } catch (Exception e) {
            log.warn("会议纪要自动关联失败（不影响会议同步）: userId={}, err={}", userId, e.getMessage());
        }
    }

    /** 待办备注：会议时间 / 地点 / 发起人 */    private static String buildMeetingNote(OaMeeting m) {
        StringBuilder note = new StringBuilder();
        note.append("会议时间：").append(TIME_FORMAT.format(m.getStartTime()))
                .append(" - ").append(TIME_FORMAT.format(m.getEndTime()));
        if (m.getLocation() != null && !m.getLocation().isBlank()) {
            note.append("\n会议地点：").append(m.getLocation());
        }
        if (m.getOrganizer() != null && !m.getOrganizer().isBlank()) {
            note.append("\n发起人：").append(m.getOrganizer());
        }
        return note.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
