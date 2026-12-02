package com.recall.service.oa;

import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.common.util.AesCipher;
import com.recall.entity.oa.OaUserConfig;
import com.recall.service.oa.browser.OaMeetingClient;
import com.recall.service.oa.browser.OaUserLockManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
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

    @Value("${recall.oa.debug-headless:true}")
    private boolean headless;

    @Value("${recall.oa.crypto-key}")
    private String cryptoKey;

    /**
     * 每日 08:10（Asia/Shanghai）抓取全部用户的待开会议。
     */
    @Scheduled(cron = "${recall.oa.meetings.cron:0 10 8 * * ?}", zone = "Asia/Shanghai")
    public void scheduledSync() {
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
            log.info("OA 待开会议抓取完成: userId={}, count={}, candidates={}",
                    userId, count, fetched.candidates());
            return count;
        } finally {
            oaUserLockManager.unlock(userId);
        }
    }
}
