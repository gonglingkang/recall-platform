package com.recall.service.oa;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.dto.requirement.MeetingMinutesSaveReq;
import com.recall.service.requirement.RequirementDocumentService;
import com.recall.vo.oa.OaMeetingVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会议 ↔ 会议纪要 关联测试。
 * <p>
 * 重点：推送后按「同一天 + 标题包含会议主题」自动关联；不同日期/无关标题不关联；
 * 手动关联/解绑与越权 404；候选会议优先当天。
 *
 * @author recall
 */
@Transactional
class OaMeetingMinutesLinkServiceTest extends BaseTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 3);

    @Autowired
    private OaMeetingMinutesLinkService linkService;
    @Autowired
    private OaMeetingService oaMeetingService;
    @Autowired
    private RequirementDocumentService requirementDocumentService;

    @Test
    void autoLink_sameDayTitleContainsMeetingTitle_shouldLink() {
        Long userId = loginAsNewUser();
        Long meetingId = givenMeeting(userId, "事件加门订住院场景分类需求传递", DAY.atTime(9, 0));
        Long docId = givenMinute(userId, "20261203 事件加门订住院场景分类需求传递会议纪要", DAY);

        int linked = linkService.autoLink(userId, DAY);

        assertEquals(1, linked);
        assertEquals(meetingId, minuteOf(userId, docId).getMeetingId());
    }

    @Test
    void autoLink_differentDay_shouldNotLink() {
        Long userId = loginAsNewUser();
        givenMeeting(userId, "需求评审", DAY.atTime(9, 0));
        Long docId = givenMinute(userId, "20261204 需求评审会议纪要", DAY.plusDays(1));

        assertEquals(0, linkService.autoLink(userId, DAY.plusDays(1)));
        assertNull(minuteOf(userId, docId).getMeetingId());
    }

    @Test
    void autoLink_unrelatedTitle_shouldNotLink() {
        Long userId = loginAsNewUser();
        givenMeeting(userId, "需求评审", DAY.atTime(9, 0));
        Long docId = givenMinute(userId, "20261203 技术方案串联会议纪要", DAY);

        assertEquals(0, linkService.autoLink(userId, DAY));
        assertNull(minuteOf(userId, docId).getMeetingId());
    }

    @Test
    void autoLink_sameDayTwoMeetings_shouldPickLongestTitleMatch() {
        Long userId = loginAsNewUser();
        givenMeeting(userId, "需求评审", DAY.atTime(9, 0));
        Long longId = givenMeeting(userId, "需求评审与排期确认", DAY.atTime(14, 0));
        Long docId = givenMinute(userId, "20261203 需求评审与排期确认会议纪要", DAY);

        linkService.autoLink(userId, DAY);

        assertEquals(longId, minuteOf(userId, docId).getMeetingId(), "取标题匹配最长的那场，减少误关联");
    }

    @Test
    void autoLink_otherUsersMinutes_shouldNotBeTouched() {
        Long ownerId = loginAsNewUser();
        Long meetingId = givenMeeting(ownerId, "需求评审", DAY.atTime(9, 0));
        Long otherDocId = givenMinute(ownerId, "20261203 需求评审会议纪要", DAY);

        Long otherUserId = loginAsNewUser();

        assertEquals(0, linkService.autoLink(otherUserId, DAY));
        assertNull(minuteOf(ownerId, otherDocId).getMeetingId());
        assertTrue(meetingId != null);
    }

    @Test
    void bind_manual_shouldLinkAndUnbindShouldClear() {
        Long userId = loginAsNewUser();
        Long meetingId = givenMeeting(userId, "需求评审", DAY.atTime(9, 0));
        Long docId = givenMinute(userId, "随手记的会议纪要", DAY);

        linkService.bind(docId, meetingId);
        assertEquals(meetingId, minuteOf(userId, docId).getMeetingId());

        linkService.unbind(docId);
        assertNull(minuteOf(userId, docId).getMeetingId());
    }

    @Test
    void bind_otherUsersMeeting_shouldThrow404() {
        Long ownerId = loginAsNewUser();
        Long meetingId = givenMeeting(ownerId, "别人的会", DAY.atTime(9, 0));

        Long userId = loginAsNewUser();
        Long docId = givenMinute(userId, "我的纪要", DAY);

        BusinessException ex = assertThrows(BusinessException.class, () -> linkService.bind(docId, meetingId));
        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    void meetingOptions_preferSameDay() {
        Long userId = loginAsNewUser();
        Long sameDayId = givenMeeting(userId, "当天的会", DAY.atTime(9, 0));
        givenMeeting(userId, "前一天的会", DAY.minusDays(1).atTime(9, 0));
        Long docId = givenMinute(userId, "当天的纪要", DAY);

        List<OaMeetingVO> options = linkService.meetingOptions(docId);

        assertEquals(1, options.size());
        assertEquals(sameDayId, options.get(0).getId());
    }

    // ===================== 辅助 =====================

    private Long givenMeeting(Long userId, String title, LocalDateTime start) {
        oaMeetingService.upsertAll(userId, List.of(new OaMeetingService.MeetingData(
                title + "@" + start, title, start, start.plusHours(1), null, "谢勇伟",
                null, null, null, "普通会议", null, null, null)));
        return oaMeetingService.listByStartDate(userId, start.toLocalDate()).stream()
                .filter(m -> title.equals(m.getTitle()))
                .findFirst().orElseThrow().getId();
    }

    private Long givenMinute(Long userId, String title, LocalDate date) {
        MeetingMinutesSaveReq req = new MeetingMinutesSaveReq();
        req.setTitle(title);
        req.setUrl("https://doc.weixin.qq.com/doc/" + System.nanoTime());
        req.setMeetingDate(date);
        return requirementDocumentService.upsertPushedMinute(userId, req, date).getId();
    }

    private com.recall.entity.requirement.RequirementDocument minuteOf(Long userId, Long docId) {
        return requirementDocumentService.getMinuteForUser(userId, docId);
    }
}
