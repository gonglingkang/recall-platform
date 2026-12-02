package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.vo.oa.OaMeetingVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OA 待开会议 Service 测试。
 * <p>
 * 重点：按 OA 唯一标识去重覆盖（改期/改地点后同步更新）、默认过滤已结束、
 * OA 里清空的字段要跟着清空、数据隔离与越权 404。
 *
 * @author recall
 */
@Transactional
class OaMeetingServiceTest extends BaseTest {

    /** MySQL DATETIME 无小数秒且会四舍五入，测试时间先截到整秒，避免读回来的秒数比预期大 1 */
    private static final LocalDateTime NOW = LocalDateTime.now().withNano(0);
    private static final String OA_KEY = "affair-1001";

    @Autowired
    private OaMeetingService oaMeetingService;

    @Test
    void upsertAll_sameKeyTwice_shouldKeepOneRowAndRefreshFields() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "需求评审", NOW.plusDays(1))));

        // 会议改期并改了地点后又同步一次
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "需求评审（改期）", NOW.plusDays(2))));

        List<OaMeetingVO> all = oaMeetingService.list(true);
        assertEquals(1, all.size(), "同一 OA 会议只保留一条");
        assertEquals("需求评审（改期）", all.get(0).getTitle());
        assertEquals(NOW.plusDays(2).withNano(0), all.get(0).getStartTime().withNano(0));
    }

    @Test
    void upsertAll_fieldRemovedInOa_shouldBeCleared() {
        Long userId = loginAsNewUser();
        OaMeetingService.MeetingData withLocation = new OaMeetingService.MeetingData(OA_KEY, "需求评审",
                NOW.plusDays(1), NOW.plusDays(1).plusHours(1), "24-404", "谢勇伟", "谢勇伟", null,
                "龚凌康\n林昭", "普通会议", "正文", null, null);
        oaMeetingService.upsertAll(userId, List.of(withLocation));

        // OA 里地点被去掉了：覆盖式刷新必须把平台里的旧地点清空（updateById 会跳过 null，这里专门盯）
        OaMeetingService.MeetingData withoutLocation = new OaMeetingService.MeetingData(OA_KEY, "需求评审",
                NOW.plusDays(1), NOW.plusDays(1).plusHours(1), null, "谢勇伟", "谢勇伟", null,
                "龚凌康\n林昭", "普通会议", "正文", null, null);
        oaMeetingService.upsertAll(userId, List.of(withoutLocation));

        assertNull(oaMeetingService.list(true).get(0).getLocation());
    }

    @Test
    void list_byDefault_shouldHideFinishedMeetings() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(
                data("affair-1", "已结束的会", NOW.minusDays(1)),
                data("affair-2", "待开的会", NOW.plusDays(1))));

        List<OaMeetingVO> upcoming = oaMeetingService.list(false);
        assertEquals(List.of("待开的会"), upcoming.stream().map(OaMeetingVO::getTitle).toList());
        assertEquals(Boolean.FALSE, upcoming.get(0).getFinished());

        List<OaMeetingVO> all = oaMeetingService.list(true);
        assertEquals(2, all.size(), "含已结束");
        assertTrue(all.stream().anyMatch(v -> Boolean.TRUE.equals(v.getFinished())));
    }

    @Test
    void list_shouldBeSortedByStartTime() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(
                data("affair-late", "后开的会", NOW.plusDays(3)),
                data("affair-soon", "先开的会", NOW.plusDays(1))));

        assertEquals(List.of("先开的会", "后开的会"),
                oaMeetingService.list(false).stream().map(OaMeetingVO::getTitle).toList());
    }

    @Test
    void list_otherUserMeetings_shouldNotBeVisible() {
        Long ownerId = loginAsNewUser();
        oaMeetingService.upsertAll(ownerId, List.of(data(OA_KEY, "别人的会", NOW.plusDays(1))));

        loginAsNewUser();

        assertTrue(oaMeetingService.list(true).isEmpty(), "只返回当前用户的会议");
    }

    @Test
    void delete_otherUserMeeting_shouldThrow404() {
        Long ownerId = loginAsNewUser();
        oaMeetingService.upsertAll(ownerId, List.of(data(OA_KEY, "别人的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();

        loginAsNewUser();

        BusinessException ex = assertThrows(BusinessException.class, () -> oaMeetingService.delete(id));
        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    void delete_ownMeeting_shouldRemoveIt() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "要删的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();

        oaMeetingService.delete(id);

        assertTrue(oaMeetingService.list(true).isEmpty());
    }

    @Test
    void upsertAll_emptyInput_shouldNotFail() {
        Long userId = loginAsNewUser();
        assertEquals(0, oaMeetingService.upsertAll(userId, List.of()));
        assertTrue(oaMeetingService.list(true).isEmpty());
    }

    @Test
    void upsertAll_overlongFields_shouldTruncateInsteadOfFailing() {
        Long userId = loginAsNewUser();
        String longText = "谢".repeat(400);
        OaMeetingService.MeetingData dirty = new OaMeetingService.MeetingData(OA_KEY, longText,
                NOW.plusDays(1), NOW.plusDays(1).plusHours(1), longText, longText, longText, longText,
                longText, longText, longText, null, null);

        // 详情页标签取值不稳时可能带出整段文字：按列宽截断入库，不能抛 Data too long
        assertEquals(1, oaMeetingService.upsertAll(userId, List.of(dirty)));

        OaMeetingVO saved = oaMeetingService.list(true).get(0);
        assertTrue(saved.getTitle().length() <= 300);
        assertTrue(saved.getHost().length() <= 100);
        assertTrue(saved.getRecorder().length() <= 100);
        assertTrue(saved.getLocation().length() <= 300);
    }

    @Test
    void cancel_ownMeeting_shouldMarkCancelled() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "临时取消的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();

        oaMeetingService.cancel(id);

        OaMeetingVO saved = oaMeetingService.list(true).get(0);
        assertEquals(1, saved.getStatus());
        assertEquals("已取消", saved.getStatusName());
    }

    @Test
    void cancel_otherUserMeeting_shouldThrow404() {
        Long ownerId = loginAsNewUser();
        oaMeetingService.upsertAll(ownerId, List.of(data(OA_KEY, "别人的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();

        loginAsNewUser();

        BusinessException ex = assertThrows(BusinessException.class, () -> oaMeetingService.cancel(id));
        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    void upsertAll_afterManualCancel_shouldKeepCancelled() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "临时取消的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();
        oaMeetingService.cancel(id);

        // 会议还在 OA 待办里时又同步了一次：手动取消不能被重置回正常
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "临时取消的会（改期）", NOW.plusDays(2))));

        OaMeetingVO saved = oaMeetingService.list(true).get(0);
        assertEquals(1, saved.getStatus());
        assertEquals("临时取消的会（改期）", saved.getTitle());
    }

    @Test
    void cancel_alreadyCancelled_shouldBeIdempotent() {
        Long userId = loginAsNewUser();
        oaMeetingService.upsertAll(userId, List.of(data(OA_KEY, "已取消的会", NOW.plusDays(1))));
        Long id = oaMeetingService.list(true).get(0).getId();

        oaMeetingService.cancel(id);
        oaMeetingService.cancel(id);

        assertEquals(1, oaMeetingService.list(true).get(0).getStatus());
    }

    private static OaMeetingService.MeetingData data(String key, String title, LocalDateTime start) {
        return new OaMeetingService.MeetingData(key, title, start, start.plusHours(1), "24-404",
                "谢勇伟", "谢勇伟", "谢勇伟", "龚凌康\n林昭", "普通会议", "正文", null, null);
    }
}
