package com.recall.service.requirement;

import com.recall.BaseTest;
import com.recall.dao.requirement.RequirementDocumentMapper;
import com.recall.dto.requirement.MeetingMinutesSaveReq;
import com.recall.entity.requirement.RequirementDocument;
import com.recall.vo.requirement.RequirementDocumentVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 会议纪要重复推送测试。
 * <p>
 * 重点：历史纪要重新推送不产生重复；已绑定需求的纪要重复推送后绑定关系不丢；
 * 同一链接历史上确实可能对应多份纪要（数据里存在），不能盲目按链接合并。
 *
 * @author recall
 */
@Transactional
class RequirementDocumentPushTest extends BaseTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 27);
    private static final String URL = "https://doc.weixin.qq.com/doc/w3_TEST";

    @Autowired
    private RequirementDocumentService documentService;
    @Autowired
    private RequirementDocumentMapper documentMapper;

    @Test
    void repush_sameUrlSameTitle_shouldUpdateWithoutDuplicateAndKeepBinding() {
        Long userId = loginAsNewUser();
        Long id = push(userId, "20260327-值对象管理评审会议纪要", URL, DAY);
        bindRequirement(id, 959L);

        Long again = push(userId, "20260327-值对象管理评审会议纪要", URL, DAY);

        assertEquals(id, again, "同一份纪要重复推送应更新原记录");
        assertEquals(1, minuteCount(userId));
        assertEquals(959L, documentMapper.selectById(id).getRequirementId(), "绑定需求不能丢");
    }

    @Test
    void repush_sameUrlTitleCorrected_shouldUpdateSameRow() {
        Long userId = loginAsNewUser();
        Long id = push(userId, "20260327-值对象管理评审会议纪要", URL, DAY);
        bindRequirement(id, 959L);

        Long again = push(userId, "20260327-值对象管理评审会议纪要（修订）", URL, DAY);

        assertEquals(id, again);
        assertEquals("20260327-值对象管理评审会议纪要（修订）", documentMapper.selectById(id).getTitle());
        assertEquals(959L, documentMapper.selectById(id).getRequirementId());
    }

    @Test
    void repush_sameTitleDifferentUrl_shouldMergeIntoOriginal() {
        Long userId = loginAsNewUser();
        Long id = push(userId, "20260327-值对象管理评审会议纪要", URL, DAY);
        bindRequirement(id, 959L);

        // 企微重新生成了链接（doc id 不同）：按标题+日期仍应回到原记录（标题未变才可识别）
        Long again = push(userId, "20260327-值对象管理评审会议纪要",
                "https://doc.weixin.qq.com/doc/w3_TEST_NEW?scode=xx", DAY);

        assertEquals(id, again);
        assertEquals(1, minuteCount(userId));
        assertEquals(URL, documentMapper.selectById(id).getUrl(), "保留原链接，不来回切换");
        assertEquals(959L, documentMapper.selectById(id).getRequirementId());
    }

    @Test
    void repush_sameUrlTitleChanged_shouldUseNewTitleWithoutDuplicate() {
        Long userId = loginAsNewUser();
        Long first = push(userId, "20260327-值对象管理评审会议纪要", URL, DAY);
        Long second = push(userId, "20260330-服务类（小方法）方法讨论纪要", URL, DAY.plusDays(3));
        bindRequirement(first, 959L);

        // 同一 URL 重新推送且文档名变了：用新文档名，仍是同一条记录（URL 即唯一标识）
        Long again = push(userId, "20260330-服务类（小方法）方法讨论纪要（定稿）", URL, DAY.plusDays(3));

        assertEquals(first, again);
        assertEquals(1, minuteCount(userId), "同 URL 重复推送不能产生第二条");
        RequirementDocument saved = documentMapper.selectById(first);
        assertEquals("20260330-服务类（小方法）方法讨论纪要（定稿）", saved.getTitle());
        assertEquals(DAY.plusDays(3), saved.getDocumentDate());
        assertEquals(959L, saved.getRequirementId(), "绑定需求不能丢");
    }

    @Test
    void push_differentUrlAndTitle_shouldInsertNew() {
        Long userId = loginAsNewUser();
        push(userId, "纪要A", URL, DAY);

        Long other = push(userId, "纪要B", "https://doc.weixin.qq.com/doc/w3_OTHER", DAY.plusDays(1));

        assertEquals(2, minuteCount(userId));
        assertEquals("纪要B", documentMapper.selectById(other).getTitle());
    }

    // ===================== 辅助 =====================

    private Long push(Long userId, String title, String url, LocalDate date) {
        MeetingMinutesSaveReq req = new MeetingMinutesSaveReq();
        req.setTitle(title);
        req.setUrl(url);
        req.setMeetingDate(date);
        return documentService.upsertPushedMinute(userId, req, date).getId();
    }

    private void bindRequirement(Long documentId, Long requirementId) {
        RequirementDocument doc = documentMapper.selectById(documentId);
        doc.setRequirementId(requirementId);
        documentMapper.updateById(doc);
    }

    private int minuteCount(Long userId) {
        return documentMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<RequirementDocument>()
                .eq(RequirementDocument::getUserId, userId)
                .eq(RequirementDocument::getType, "3")).size();
    }
}
