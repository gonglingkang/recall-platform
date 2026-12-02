package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.dto.oa.OaConfigSaveReq;
import com.recall.entity.oa.OaUserConfig;
import com.recall.service.oa.browser.OaMeetingClient;
import com.recall.service.oa.browser.OaUserLockManager;
import com.recall.vo.oa.OaMeetingVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OA 待开会议同步 Service 测试。
 * <p>
 * 浏览器客户端 Mock，不真正登录 OA；重点：抓到即写入、浏览器被占用时拒绝、未配置时提示、数据隔离。
 *
 * @author recall
 */
@Transactional
class OaMeetingSyncServiceTest extends BaseTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 3, 9, 0);

    @MockBean
    private OaMeetingClient oaMeetingClient;

    @Autowired
    private OaMeetingSyncService oaMeetingSyncService;
    @Autowired
    private OaMeetingService oaMeetingService;
    @Autowired
    private OaConfigService oaConfigService;
    @Autowired
    private OaUserLockManager oaUserLockManager;

    private Long userId;
    private OaUserConfig config;

    @BeforeEach
    void setUp() {
        userId = loginAsNewUser();
        saveOaConfig();
        config = oaConfigService.loadByUserId(userId);
    }

    @Test
    void syncUser_shouldUpsertMeetingsFromOa() {
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(
                new OaMeetingClient.MeetingRow("affair-1", "事件加门订住院场景分类需求传递", START, START.plusHours(1),
                        "24-404小会议（应急指挥办公室）", "谢勇伟", "谢勇伟", "谢勇伟", "龚凌康\n林昭",
                        "普通会议", "正文 https://doc.weixin.qq.com/doc/x", "https://doc.weixin.qq.com/doc/x",
                        "https://oa.example.com/seeyon/collaboration/collaboration.do?affairId=1")), 1));

        int count = oaMeetingSyncService.syncUser(config);

        assertEquals(1, count);
        List<OaMeetingVO> list = oaMeetingService.list(true);
        assertEquals(1, list.size());
        OaMeetingVO m = list.get(0);
        assertEquals("事件加门订住院场景分类需求传递", m.getTitle());
        assertEquals(START, m.getStartTime());
        assertEquals("24-404小会议（应急指挥办公室）", m.getLocation());
        assertEquals("谢勇伟", m.getOrganizer());
        assertEquals("龚凌康\n林昭", m.getAttendees());
        assertEquals("https://doc.weixin.qq.com/doc/x", m.getDocUrl());
        verify(oaMeetingClient).fetchMeetings(eq(config.getOaBaseUrl()), eq(config.getUsername()), eq("oa-pass"), anyBoolean());
    }

    @Test
    void syncUser_twice_shouldNotDuplicate() {
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(
                new OaMeetingClient.MeetingRow("affair-1", "需求评审", START, START.plusHours(1),
                        null, "谢勇伟", "", "", "", null, null, null, null)), 1));

        oaMeetingSyncService.syncUser(config);
        oaMeetingSyncService.syncUser(config);

        assertEquals(1, oaMeetingService.list(true).size());
    }

    @Test
    void syncUser_browserBusy_shouldReject() {
        assertTrue(oaUserLockManager.tryLock(userId), "模拟工时同步/考勤抓取正持有 OA 用户锁");
        try {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> oaMeetingSyncService.syncUser(config));
            assertEquals(ResultCode.OA_SYNC_RUNNING.getCode(), ex.getCode());
        } finally {
            oaUserLockManager.unlock(userId);
        }
    }

    @Test
    void syncUser_shouldReleaseLockAfterSync() {
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(
                new OaMeetingClient.MeetingRow("affair-1", "需求评审", START, START.plusHours(1),
                        null, "谢勇伟", "", "", "", null, null, null, null)), 1));

        oaMeetingSyncService.syncUser(config);

        // 锁已释放：其他 OA 操作（同步工时/抓考勤）可以继续
        assertTrue(oaUserLockManager.tryLock(userId));
        oaUserLockManager.unlock(userId);
    }

    @Test
    void syncUser_nothingParsed_shouldFailWithClearMessage() {
        // 有待办但一条都没读出来（如详情页打不开）：必须报错，不能当成「会议全取消了」
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(), 1));

        BusinessException ex = assertThrows(BusinessException.class, () -> oaMeetingSyncService.syncUser(config));

        assertEquals(ResultCode.OA_SYNC_FAILED.getCode(), ex.getCode());
        assertTrue(oaMeetingService.list(true).isEmpty());
        // 失败也必须释放用户锁
        assertTrue(oaUserLockManager.tryLock(userId));
        oaUserLockManager.unlock(userId);
    }

    @Test
    void syncCurrentUser_oaNotConfigured_shouldThrow4801() {
        loginAsNewUser(); // 新用户，未配置 OA

        BusinessException ex = assertThrows(BusinessException.class, () -> oaMeetingSyncService.syncCurrentUser());

        assertEquals(ResultCode.OA_CONFIG_INCOMPLETE.getCode(), ex.getCode());
    }

    @Test
    void syncUser_otherUserMeetings_shouldNotBeVisible() {
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(
                new OaMeetingClient.MeetingRow("affair-1", "我的会", START, START.plusHours(1),
                        null, null, null, null, null, null, null, null, null)), 1));
        oaMeetingSyncService.syncUser(config);

        loginAsNewUser();

        assertTrue(oaMeetingService.list(true).isEmpty());
    }

    @Test
    void syncUser_meetingGoneFromOa_shouldMarkCancelledOnlyForUpcoming() {
        // 之前同步过两场：一场还没开始、一场已经开始
        LocalDateTime now = LocalDateTime.now();
        oaMeetingService.upsertAll(userId, List.of(
                data("affair-future", "还没开始的会", now.plusDays(1)),
                data("affair-past", "已经开始的会", now.minusHours(2))));
        // 本次 OA 待办里只剩另一场，上面两场都不在了
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(
                        new OaMeetingClient.MeetingRow("affair-present", "还在会里的会", now.plusDays(2),
                                now.plusDays(2).plusHours(1), null, null, null, null, null, null, null, null, null)), 1));

        oaMeetingSyncService.syncUser(config);

        Map<String, Integer> statusByTitle = oaMeetingService.list(true).stream()
                .collect(Collectors.toMap(OaMeetingVO::getTitle, OaMeetingVO::getStatus));
        assertEquals(1, statusByTitle.get("还没开始的会"), "未开始且从待办消失 → 已取消");
        assertEquals(0, statusByTitle.get("已经开始的会"), "已开始的不算取消（正常结束后也会消失）");
        assertEquals(0, statusByTitle.get("还在会里的会"), "仍在待办里 → 正常");
        assertEquals("已取消", oaMeetingService.list(true).stream()
                .filter(m -> "还没开始的会".equals(m.getTitle())).findFirst().orElseThrow().getStatusName());
    }

    @Test
    void syncUser_noPendingMeetings_shouldCancelUpcomingWithoutError() {
        LocalDateTime now = LocalDateTime.now();
        oaMeetingService.upsertAll(userId, List.of(data("affair-future", "会被取消的会", now.plusDays(1))));
        // OA 待办里没有任何会议（唯一那场被取消了）
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(), 0));

        int count = oaMeetingSyncService.syncUser(config);

        assertEquals(0, count);
        assertEquals(1, oaMeetingService.list(true).get(0).getStatus());
    }

    @Test
    void syncUser_detailUnreadable_shouldNotCancelExistingMeetings() {
        LocalDateTime now = LocalDateTime.now();
        oaMeetingService.upsertAll(userId, List.of(data("affair-future", "不该被误取消的会", now.plusDays(1))));
        // 有待办但都读不出来：这是故障，不能把已有会议标成取消
        when(oaMeetingClient.fetchMeetings(any(), any(), any(), anyBoolean())).thenReturn(
                new OaMeetingClient.FetchResult(List.of(), 2));

        assertThrows(BusinessException.class, () -> oaMeetingSyncService.syncUser(config));

        assertEquals(0, oaMeetingService.list(true).get(0).getStatus());
    }

    private static OaMeetingService.MeetingData data(String key, String title, LocalDateTime start) {
        return new OaMeetingService.MeetingData(key, title, start, start.plusHours(1), null,
                "谢勇伟", null, null, null, "普通会议", null, null, null);
    }

    private void saveOaConfig() {
        OaConfigSaveReq req = new OaConfigSaveReq();
        req.setOaBaseUrl("https://oa.example.com/seeyon");
        req.setUsername("oa-user");
        req.setPassword("oa-pass");
        req.setDevProjectName("中台底座（三期）");
        req.setLeaveProjectName("请假-产研中心中台事业群中台架构研发部");
        req.setAutoSync(true);
        oaConfigService.save(req);
    }
}
