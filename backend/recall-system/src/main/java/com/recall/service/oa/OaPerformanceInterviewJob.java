package com.recall.service.oa;

import com.recall.entity.oa.OaUserConfig;
import com.recall.enums.SystemTaskKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 绩效面谈定时检查。
 * <p>
 * 绩效面谈由行政统一发起、时间不固定：每天中午检查一次门户待办，有则自动填写并暂存、企微通知。
 *
 * @author recall
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OaPerformanceInterviewJob {

    private final OaConfigService oaConfigService;
    private final OaPerformanceInterviewService performanceInterviewService;
    private final com.recall.service.systemtask.SystemTaskLogSupport logSupport;
    private final com.recall.service.holiday.HolidayService holidayService;

    @Value("${recall.system-tasks.owner-user-id:140}")
    private Long systemTaskOwnerId;

    @Scheduled(cron = "${recall.oa.performance-interview.cron:0 0 12 * * ?}", zone = "Asia/Shanghai")
    public void check() {
        // 只在工作日检查：周末/法定节假日跳过（补班日按工作日）
        if (holidayService.isRestDay(java.time.LocalDate.now())) {
            return;
        }
        logSupport.runAuto(SystemTaskKey.PERFORMANCE_INTERVIEW, systemTaskOwnerId, () -> {
            log.info("绩效面谈定时检查开始");
            int handled = 0;
            for (OaUserConfig config : oaConfigService.listAll()) {
                try {
                    var result = performanceInterviewService.scanAndFill(config);
                    if (result.found()) {
                        handled++;
                    }
                } catch (Exception e) {
                    log.warn("绩效面谈定时检查失败: userId={}, err={}", config.getUserId(), e.getMessage());
                }
            }
            log.info("绩效面谈定时检查结束: 发现待办用户数={}", handled);
            return "发现待办用户数 " + handled;
        });
    }
}
