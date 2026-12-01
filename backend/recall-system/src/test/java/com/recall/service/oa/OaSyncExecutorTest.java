package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.dao.oa.OaSyncLogMapper;
import com.recall.entity.oa.OaSyncLog;
import com.recall.enums.OaSyncStatus;
import com.recall.enums.OaSyncTriggerType;
import com.recall.service.oa.browser.OaPlaywrightClient;
import com.recall.service.oa.browser.OaSyncExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * OA 同步执行器的「结束语义」测试。
 * <p>
 * 结束回调里的真假决定请假会不会被标记为「已写入 OA」：只有本次真的暂存成功才算，
 * 失败、以及「协同已不在待办」被判为已提交都不算。
 * <p>
 * 执行器直接 new（不经 @Async 代理），在测试线程里同步跑，日志读写才落在测试事务内；浏览器客户端 Mock。
 *
 * @author recall
 */
@Transactional
class OaSyncExecutorTest extends BaseTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 23);
    private static final String BASE_URL = "https://oa.example.com/seeyon";

    @MockBean
    private OaPlaywrightClient oaPlaywrightClient;
    @Autowired
    private OaSyncLogMapper oaSyncLogMapper;

    private Long userId;
    private OaSyncExecutor executor;
    private OaContentBuilder.WeekPlan plan;

    @BeforeEach
    void setUp() {
        userId = loginAsNewUser();
        executor = new OaSyncExecutor(oaSyncLogMapper, oaPlaywrightClient);
        plan = new OaContentBuilder.WeekPlan(MONDAY,
                List.of(new OaContentBuilder.DayFillPlan(MONDAY, List.of(
                        new OaContentBuilder.FillRow("中台底座（三期）", false, "1、需求澄清，进度100%", 1.0)), null)),
                null);
    }

    @Test
    void execute_savedToOa_shouldFinishSuccessAndReportSynced() {
        Long logId = insertLog(OaSyncStatus.RUNNING);
        AtomicBoolean synced = new AtomicBoolean(false);

        executor.execute(logId, BASE_URL, "oa-user", "oa-pass", plan, true, synced::set);

        assertTrue(synced.get(), "暂存成功才算已写入");
        OaSyncLog row = oaSyncLogMapper.selectById(logId);
        assertEquals(Integer.valueOf(OaSyncStatus.SUCCESS.getCode()), row.getStatus());
        assertEquals("暂存待办完成（仅2026-11-23）", row.getStep());
        verify(oaPlaywrightClient, times(1)).run(eq(BASE_URL), eq("oa-user"), eq("oa-pass"), same(plan), eq(true), any(), any());
    }

    @Test
    void execute_failedOnBothAttempts_shouldFinishFailedAndReportNotSynced() {
        Long logId = insertLog(OaSyncStatus.RUNNING);
        doThrow(new OaPlaywrightClient.OaSyncException("页面崩溃"))
                .when(oaPlaywrightClient).run(any(), any(), any(), any(), anyBoolean(), any(), any());
        AtomicBoolean synced = new AtomicBoolean(true);

        executor.execute(logId, BASE_URL, "oa-user", "oa-pass", plan, true, synced::set);

        assertFalse(synced.get(), "失败不能算已写入");
        verify(oaPlaywrightClient, times(2)).run(any(), any(), any(), any(), anyBoolean(), any(), any());
        OaSyncLog row = oaSyncLogMapper.selectById(logId);
        assertEquals(Integer.valueOf(OaSyncStatus.FAILED.getCode()), row.getStatus());
        assertEquals("页面崩溃", row.getErrorMsg());
    }

    @Test
    void execute_collabGoneWithoutEarlierSuccess_shouldFinishFailedAndReportNotSynced() {
        Long logId = insertLog(OaSyncStatus.RUNNING);
        doThrow(new OaPlaywrightClient.CollabNotFoundException("本周 OA 工时日填报协同未发起"))
                .when(oaPlaywrightClient).run(any(), any(), any(), any(), anyBoolean(), any(), any());
        AtomicBoolean synced = new AtomicBoolean(true);

        executor.execute(logId, BASE_URL, "oa-user", "oa-pass", plan, true, synced::set);

        assertFalse(synced.get());
        OaSyncLog row = oaSyncLogMapper.selectById(logId);
        assertEquals(Integer.valueOf(OaSyncStatus.FAILED.getCode()), row.getStatus());
        assertEquals(Boolean.FALSE, row.getOaSubmitted());
    }

    @Test
    void execute_collabGoneAfterEarlierSuccess_shouldMarkSubmittedWithoutReportingSynced() {
        // 该周此前同步成功过（协同曾存在）：协同不在待办 = 用户已在 OA 提交，不是本次写入的
        insertLog(OaSyncStatus.SUCCESS);
        Long logId = insertLog(OaSyncStatus.RUNNING);
        doThrow(new OaPlaywrightClient.CollabNotFoundException("协同不在待办"))
                .when(oaPlaywrightClient).run(any(), any(), any(), any(), anyBoolean(), any(), any());
        AtomicBoolean synced = new AtomicBoolean(true);

        executor.execute(logId, BASE_URL, "oa-user", "oa-pass", plan, true, synced::set);

        assertFalse(synced.get(), "被判为「已提交」不等于本次写入成功");
        OaSyncLog row = oaSyncLogMapper.selectById(logId);
        assertEquals(Integer.valueOf(OaSyncStatus.SUCCESS.getCode()), row.getStatus());
        assertEquals(Boolean.TRUE, row.getOaSubmitted());
    }

    /** 写一条该周的同步日志，返回日志 id */
    private Long insertLog(OaSyncStatus status) {
        OaSyncLog row = new OaSyncLog();
        row.setUserId(userId);
        row.setWeekStart(MONDAY);
        row.setTriggerType(OaSyncTriggerType.MANUAL.getCode());
        row.setStatus(status.getCode());
        row.setStep("测试日志");
        row.setOaSubmitted(false);
        row.setStartTime(LocalDateTime.now());
        row.setEndTime(status == OaSyncStatus.RUNNING ? null : LocalDateTime.now());
        oaSyncLogMapper.insert(row);
        return row.getId();
    }
}
