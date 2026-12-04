package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.dao.oa.OaPerformanceInterviewMapper;
import com.recall.dto.oa.OaConfigSaveReq;
import com.recall.entity.oa.OaPerformanceInterview;
import com.recall.entity.oa.OaUserConfig;
import com.recall.service.oa.browser.OaPerformanceReviewClient;
import com.recall.service.performance.PerformanceReviewService;
import com.recall.service.reminder.ReminderPushService;
import com.recall.vo.performance.PerformanceReviewVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 绩效面谈自动填写 Service 测试。
 * <p>
 * 浏览器客户端 Mock，重点：成功暂存后落库并推送四段内容；已填写过不重复；失败落库，
 * 同一失败原因不重复推送。
 *
 * @author recall
 */
@Transactional
class OaPerformanceInterviewServiceTest extends BaseTest {

    private static final String TITLE = "绩效面谈表-龚凌康-2026-11-19";
    private static final String PERIOD = "2026-10";

    @MockBean
    private OaPerformanceReviewClient performanceReviewClient;
    @MockBean
    private PerformanceReviewService performanceReviewService;
    @MockBean
    private ReminderPushService reminderPushService;

    @Autowired
    private OaPerformanceInterviewService interviewService;
    @Autowired
    private OaPerformanceInterviewMapper interviewMapper;
    @Autowired
    private OaConfigService oaConfigService;

    private Long userId;
    private OaUserConfig config;

    @BeforeEach
    void setUp() {
        userId = loginAsNewUser();
        OaConfigSaveReq req = new OaConfigSaveReq();
        req.setOaBaseUrl("https://oa.example.com/seeyon");
        req.setUsername("oa-user");
        req.setPassword("oa-pass");
        req.setDevProjectName("中台底座（三期）");
        req.setLeaveProjectName("请假-产研中心中台事业群中台架构研发部");
        req.setAutoSync(false);
        oaConfigService.save(req);
        config = oaConfigService.loadByUserId(userId);

        when(performanceReviewService.generate(anyString()))
                .thenReturn(PerformanceReviewVO.builder()
                        .highlights("亮点内容")
                        .shortcomings("不足内容")
                        .deviationAnalysis("偏差原因")
                        .nextFocus("下期重点")
                        .build());
    }

    @Test
    @SuppressWarnings("unchecked")
    void scanAndFill_success_shouldSaveRecordAndPushFullContent() {
        when(performanceReviewClient.fill(any(), any(), any(), anyBoolean(), any(), any()))
                .thenAnswer(inv -> {
                    Function<String, OaPerformanceReviewClient.Sections> provider = inv.getArgument(4);
                    provider.apply(PERIOD);
                    return new OaPerformanceReviewClient.FillResult(true, false, TITLE, PERIOD, true, null);
                });

        OaPerformanceReviewClient.FillResult result = interviewService.scanAndFill(config);

        assertTrue(result.filled());
        List<OaPerformanceInterview> records = interviewMapper.selectList(null);
        assertEquals(1, records.size());
        OaPerformanceInterview record = records.get(0);
        assertEquals(TITLE, record.getTitle());
        assertEquals(PERIOD, record.getPeriod());
        assertEquals(1, record.getStatus());
        assertTrue(record.getContent().contains("【本期工作亮点】"));
        verify(reminderPushService).pushMessage(eq(userId), contains("绩效面谈已填写"));
        verify(reminderPushService).pushMessage(eq(userId), contains("亮点内容"));
    }

    @Test
    void scanAndFill_alreadyFilled_shouldSkipEverything() {
        when(performanceReviewClient.fill(any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new OaPerformanceReviewClient.FillResult(true, true, TITLE, null, true, null));

        OaPerformanceReviewClient.FillResult result = interviewService.scanAndFill(config);

        assertTrue(result.skipped());
        verify(reminderPushService, never()).pushMessage(any(), any());
        assertTrue(interviewMapper.selectList(null).isEmpty());
    }

    @Test
    void scanAndFill_failure_shouldSaveFailedAndPushOnce() {
        when(performanceReviewClient.fill(any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new OaPerformanceReviewClient.FillResult(true, false, TITLE, PERIOD, false, "表单 iframe 未找到"));

        interviewService.scanAndFill(config);

        OaPerformanceInterview record = interviewMapper.selectList(null).get(0);
        assertEquals(2, record.getStatus());
        assertEquals("表单 iframe 未找到", record.getErrorMsg());
        verify(reminderPushService).pushMessage(eq(userId), contains("绩效面谈自动填写失败"));

        // 同一失败原因再次检查：不重复推送
        interviewService.scanAndFill(config);
        verify(reminderPushService).pushMessage(any(), any());
    }
}
