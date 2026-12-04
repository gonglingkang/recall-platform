package com.recall.service.oa;

import com.recall.entity.oa.OaUserConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

    @Scheduled(cron = "${recall.oa.performance-interview.cron:0 0 12 * * ?}", zone = "Asia/Shanghai")
    public void check() {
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
    }
}
