package com.recall.service.oa;

import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.entity.requirement.RequirementDocument;
import com.recall.service.requirement.RequirementDocumentService;
import com.recall.vo.oa.OaMeetingVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 会议 ↔ 会议纪要 关联 Service。
 * <p>
 * 纪要由外部系统推送（标题通常含日期和会议主题，如「20261112 事件实现方案评审会议纪要」），
 * 推送时按「同一天 + 会议主题出现在纪要标题里」自动关联；匹配不到时可在「文档中转」手动关联。
 * 本 Service 同时依赖 OA 会议与需求文档两个域，避免两个域互相依赖。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaMeetingMinutesLinkService {

    /** 自动匹配时会议主题至少这么长，避免「周会」之类的短标题误命中 */
    private static final int MIN_TITLE_LENGTH = 4;

    private static final int NEARBY_DAYS = 7;

    private final OaMeetingService oaMeetingService;
    private final RequirementDocumentService requirementDocumentService;

    /**
     * 自动关联某天尚未关联会议的纪要。
     *
     * @param userId 用户
     * @param date   会议/纪要日期
     * @return 本次关联成功的纪要数
     */
    public int autoLink(Long userId, LocalDate date) {
        if (date == null) {
            return 0;
        }
        List<OaMeetingVO> meetings = oaMeetingService.listByStartDate(userId, date);
        if (meetings.isEmpty()) {
            return 0;
        }
        int linked = 0;
        for (RequirementDocument minute : requirementDocumentService.listUnlinkedMinutesOn(userId, date)) {
            String minuteTitle = normalize(minute.getTitle());
            OaMeetingVO matched = meetings.stream()
                    .filter(m -> {
                        String meetingTitle = normalize(m.getTitle());
                        return meetingTitle.length() >= MIN_TITLE_LENGTH && minuteTitle.contains(meetingTitle);
                    })
                    // 同一天多场会时取标题匹配最长的，减少误关联
                    .max(Comparator.comparingInt(m -> normalize(m.getTitle()).length()))
                    .orElse(null);
            if (matched != null) {
                requirementDocumentService.linkMeeting(userId, minute.getId(), matched.getId());
                linked++;
            }
        }
        if (linked > 0) {
            log.info("会议纪要自动关联会议: userId={}, date={}, count={}", userId, date, linked);
        }
        return linked;
    }

    /**
     * 手动关联纪要 ↔ 会议（当前用户）。
     *
     * @param documentId 纪要 ID
     * @param meetingId  会议 ID
     */
    public void bind(Long documentId, Long meetingId) {
        Long userId = UserContextHolder.requireUserId();
        if (requirementDocumentService.getMinuteForUser(userId, documentId) == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        if (oaMeetingService.getForUser(userId, meetingId) == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议不存在或无权访问");
        }
        requirementDocumentService.linkMeeting(userId, documentId, meetingId);
    }

    /**
     * 解除纪要 ↔ 会议的关联（当前用户）。
     *
     * @param documentId 纪要 ID
     */
    public void unbind(Long documentId) {
        Long userId = UserContextHolder.requireUserId();
        if (requirementDocumentService.getMinuteForUser(userId, documentId) == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        requirementDocumentService.unlinkMeeting(userId, documentId);
    }

    /**
     * 手动关联时的候选会议：优先纪要当天，当天没有则取前后一周。
     *
     * @param documentId 纪要 ID
     * @return 候选会议（最多 50 场）
     */
    public List<OaMeetingVO> meetingOptions(Long documentId) {
        Long userId = UserContextHolder.requireUserId();
        RequirementDocument minute = requirementDocumentService.getMinuteForUser(userId, documentId);
        if (minute == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        List<OaMeetingVO> sameDay = oaMeetingService.listByStartDate(userId, minute.getDocumentDate());
        if (!sameDay.isEmpty()) {
            return sameDay;
        }
        List<OaMeetingVO> nearby = new ArrayList<>();
        for (int offset = -NEARBY_DAYS; offset <= NEARBY_DAYS; offset++) {
            nearby.addAll(oaMeetingService.listByStartDate(userId, minute.getDocumentDate().plusDays(offset)));
        }
        return nearby.stream()
                .sorted(Comparator.comparing(OaMeetingVO::getStartTime))
                .limit(50)
                .toList();
    }

    /** 标题归一化：去空白和常见标点，避免「会议 纪要」这类差异影响匹配 */
    private static String normalize(String title) {
        return title == null ? "" : title.replaceAll("[\\s\\p{Punct}，。、；：（）《》【】]", "");
    }
}
