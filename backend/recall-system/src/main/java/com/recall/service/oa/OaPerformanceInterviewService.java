package com.recall.service.oa;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContext;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.common.util.AesCipher;
import com.recall.dao.oa.OaPerformanceInterviewMapper;
import com.recall.entity.oa.OaPerformanceInterview;
import com.recall.entity.oa.OaUserConfig;
import com.recall.service.oa.browser.OaPerformanceReviewClient;
import com.recall.service.oa.browser.OaUserLockManager;
import com.recall.service.performance.PerformanceReviewService;
import com.recall.service.reminder.ReminderPushService;
import com.recall.vo.performance.PerformanceReviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;

/**
 * OA 绩效面谈自动填写 Service。
 * <p>
 * 绩效面谈由行政统一发起（时间不固定）：每天中午检查门户待办是否出现「绩效面谈」，
 * 有则按表单详情里的「考核期」生成四段内容，填入表单并只点「暂存待办」，再企微通知。
 * 面谈月份以详情为准（标题里的日期不可靠）。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaPerformanceInterviewService {

    private static final int STATUS_DISCOVERED = 0;
    private static final int STATUS_FILLED = 1;
    private static final int STATUS_FAILED = 2;

    private final OaConfigService oaConfigService;
    private final OaPerformanceReviewClient performanceReviewClient;
    private final OaUserLockManager oaUserLockManager;
    private final OaPerformanceInterviewMapper interviewMapper;
    private final PerformanceReviewService performanceReviewService;
    private final ReminderPushService reminderPushService;

    @Value("${recall.oa.debug-headless:true}")
    private boolean headless;

    @Value("${recall.oa.crypto-key}")
    private String cryptoKey;

    /**
     * 探测当前用户的绩效面谈表单结构（只读，不填写不暂存）。
     *
     * @param userId 用户
     * @return 探测结果
     */
    public OaPerformanceReviewClient.DiscoverResult discoverForUser(Long userId) {
        OaUserConfig config = requireConfig(userId);
        if (!oaUserLockManager.tryLock(userId)) {
            throw new BusinessException(ResultCode.OA_SYNC_RUNNING, "OA 正在同步工时或考勤，请稍后再试");
        }
        try {
            String password = AesCipher.decrypt(config.getPasswordCipher(), cryptoKey);
            OaPerformanceReviewClient.DiscoverResult result = performanceReviewClient.discover(
                    config.getOaBaseUrl(), config.getUsername(), password, headless);
            log.info("绩效面谈探测: userId={}, found={}, textarea={}, err={}",
                    userId, result.found(), result.textareaCount(), result.error());
            return result;
        } finally {
            oaUserLockManager.unlock(userId);
        }
    }

    /**
     * 检查并自动填写指定用户的绩效面谈（页面手动触发用）。
     *
     * @param userId 用户
     * @return 本次结果
     */
    public OaPerformanceReviewClient.FillResult scanAndFillByUserId(Long userId) {
        return scanAndFill(requireConfig(userId));
    }

    /**
     * 检查并自动填写该用户的绩效面谈（每天中午定时 / 手动触发共用）。
     *
     * @param config 用户的 OA 配置
     * @return 本次结果
     */
    public OaPerformanceReviewClient.FillResult scanAndFill(OaUserConfig config) {
        Long userId = config.getUserId();
        if (!oaUserLockManager.tryLock(userId)) {
            log.info("绩效面谈检查跳过（OA 浏览器被占用）: userId={}", userId);
            return new OaPerformanceReviewClient.FillResult(false, false, null, null, false, "OA 浏览器被占用");
        }
        AtomicReference<OaPerformanceReviewClient.Sections> generated = new AtomicReference<>();
        try {
            String password = AesCipher.decrypt(config.getPasswordCipher(), cryptoKey);
            OaPerformanceReviewClient.FillResult result = performanceReviewClient.fill(
                    config.getOaBaseUrl(), config.getUsername(), password, headless,
                    period -> {
                        OaPerformanceReviewClient.Sections sections = generateSections(userId, period);
                        generated.set(sections);
                        return sections;
                    },
                    title -> hasFilled(userId, title));
            if (result.found() && !result.skipped()) {
                // 先通知（需要对比上一次失败原因），再落库；没找到待办（title 为空）时不落库
                notifyResult(userId, result, generated.get());
                saveResult(userId, result, generated.get());
            }
            return result;
        } finally {
            oaUserLockManager.unlock(userId);
        }
    }

    // ===================== 内容生成 =====================

    /** 用平台绩效面谈生成能力产出四段；生成服务依赖登录上下文，这里临时注入该用户上下文 */
    private OaPerformanceReviewClient.Sections generateSections(Long userId, String period) {
        UserContext previous = UserContextHolder.get();
        UserContextHolder.set(UserContext.builder().userId(userId).username("system").build());
        try {
            PerformanceReviewVO vo = performanceReviewService.generate(period);
            return new OaPerformanceReviewClient.Sections(
                    vo.getHighlights(), vo.getShortcomings(), vo.getDeviationAnalysis(), vo.getNextFocus());
        } catch (Exception e) {
            log.warn("绩效面谈内容生成失败: userId={}, period={}, err={}", userId, period, e.getMessage());
            return null;
        } finally {
            if (previous == null) {
                UserContextHolder.clear();
            } else {
                UserContextHolder.set(previous);
            }
        }
    }

    // ===================== 记录与通知 =====================

    private boolean hasFilled(Long userId, String title) {
        Long count = interviewMapper.selectCount(new LambdaQueryWrapper<OaPerformanceInterview>()
                .eq(OaPerformanceInterview::getUserId, userId)
                .eq(OaPerformanceInterview::getTitle, title)
                .eq(OaPerformanceInterview::getStatus, STATUS_FILLED));
        return count != null && count > 0;
    }

    /** 成功/失败都落库：同用户同标题唯一，失败会重试并覆盖原因 */
    private void saveResult(Long userId, OaPerformanceReviewClient.FillResult result,
                            OaPerformanceReviewClient.Sections sections) {
        OaPerformanceInterview record = interviewMapper.selectOne(new LambdaQueryWrapper<OaPerformanceInterview>()
                .eq(OaPerformanceInterview::getUserId, userId)
                .eq(OaPerformanceInterview::getTitle, result.title()));
        boolean creating = record == null;
        if (creating) {
            record = new OaPerformanceInterview();
            record.setUserId(userId);
            record.setTitle(result.title());
        }
        record.setPeriod(result.period());
        record.setStatus(result.filled() ? STATUS_FILLED : STATUS_FAILED);
        record.setContent(sections == null ? null : formatContent(sections));
        record.setErrorMsg(result.filled() ? null : truncate(result.error(), 1000));
        record.setFilledAt(result.filled() ? LocalDateTime.now() : null);
        if (creating) {
            interviewMapper.insert(record);
        } else {
            interviewMapper.updateById(record);
        }
        log.info("绩效面谈记录: userId={}, title={}, filled={}", userId, result.title(), result.filled());
    }

    /** 填写成功推送完整内容；失败只在首次或原因变化时推送，避免每天重复打扰 */
    private void notifyResult(Long userId, OaPerformanceReviewClient.FillResult result,
                              OaPerformanceReviewClient.Sections sections) {
        if (result.filled()) {
            String content = "## 绩效面谈已填写（已暂存）\n\n"
                    + "**面谈表**：" + result.title() + "\n"
                    + "**考核期**：" + result.period() + "\n\n"
                    + formatContentForMessage(sections)
                    + "\n> 已在 OA 暂存，**没有提交**；请到 OA 核对后手动提交。";
            reminderPushService.pushMessage(userId, content);
            return;
        }
        if (result.title() == null) {
            return; // 没有待办，不打扰
        }
        OaPerformanceInterview existing = interviewMapper.selectOne(new LambdaQueryWrapper<OaPerformanceInterview>()
                .eq(OaPerformanceInterview::getUserId, userId)
                .eq(OaPerformanceInterview::getTitle, result.title()));
        String previousError = existing == null ? null : existing.getErrorMsg();
        if (previousError != null && previousError.equals(truncate(result.error(), 1000))) {
            return; // 与上次失败原因相同，不重复推送
        }
        String content = "## 绩效面谈自动填写失败\n\n"
                + "**面谈表**：" + result.title() + "\n"
                + "**原因**：" + (result.error() == null ? "未知" : result.error());
        reminderPushService.pushMessage(userId, content);
    }

    private OaUserConfig requireConfig(Long userId) {
        OaUserConfig config = oaConfigService.loadByUserId(userId);
        if (config == null || config.getUsername() == null || config.getUsername().isBlank()) {
            throw new BusinessException(ResultCode.OA_CONFIG_INCOMPLETE);
        }
        return config;
    }

    private static String formatContent(OaPerformanceReviewClient.Sections s) {
        return "【本期工作亮点】\n" + s.highlights()
                + "\n【本期工作不足】\n" + s.shortcomings()
                + "\n【偏差原因分析】\n" + s.deviation()
                + "\n【下期工作重点或改进建议】\n" + s.nextFocus();
    }

    private static String formatContentForMessage(OaPerformanceReviewClient.Sections s) {
        return "### 本期工作亮点\n" + s.highlights()
                + "\n\n### 本期工作不足\n" + s.shortcomings()
                + "\n\n### 偏差原因分析\n" + s.deviation()
                + "\n\n### 下期工作重点或改进建议\n" + s.nextFocus() + "\n";
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
