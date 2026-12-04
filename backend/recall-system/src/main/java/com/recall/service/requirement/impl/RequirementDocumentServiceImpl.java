package com.recall.service.requirement.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.dao.requirement.RequirementDocumentMapper;
import com.recall.dto.requirement.MeetingMinutesQuickCreateReq;
import com.recall.dto.requirement.MeetingMinutesSaveReq;
import com.recall.dto.requirement.RequirementCreateReq;
import com.recall.dto.requirement.RequirementDocumentCreateReq;
import com.recall.entity.requirement.RequirementDocument;
import com.recall.enums.RequirementDocumentType;
import com.recall.service.requirement.RequirementDocumentService;
import com.recall.service.requirement.RequirementService;
import com.recall.vo.requirement.RequirementDocumentVO;
import com.recall.vo.requirement.RequirementVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/**
 * 需求文档 Service 实现，管理 requirement_documents 表的数据访问。
 * <p>
 * 持有 RequirementDocumentMapper；校验需求归属走 {@link RequirementService}（不直接注入 RequirementMapper）。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequirementDocumentServiceImpl implements RequirementDocumentService {

    private final RequirementDocumentMapper requirementDocumentMapper;
    @Lazy
    private final RequirementService requirementService;

    @Override
    public RequirementDocumentVO create(Long requirementId, RequirementDocumentCreateReq req) {
        Long userId = UserContextHolder.requireUserId();
        // 校验需求存在且属于当前用户（越权统一 404）
        requirementService.checkOwned(requirementId);
        RequirementDocument doc = new RequirementDocument();
        doc.setUserId(userId);
        doc.setRequirementId(requirementId);
        doc.setType(req.getType().getValue());
        doc.setTitle(req.getTitle());
        doc.setUrl(req.getUrl());
        doc.setDocumentDate(req.getDocumentDate());
        requirementDocumentMapper.insert(doc);
        return toVO(doc);
    }

    @Override
    public void delete(Long documentId) {
        loadOwned(documentId);
        requirementDocumentMapper.deleteById(documentId);
    }

    @Override
    public List<RequirementDocumentVO> listByRequirement(Long requirementId) {
        List<RequirementDocument> docs = requirementDocumentMapper.selectList(
                new LambdaQueryWrapper<RequirementDocument>()
                        .eq(RequirementDocument::getRequirementId, requirementId)
                        .orderByAsc(RequirementDocument::getId));
        if (docs.isEmpty()) {
            return Collections.emptyList();
        }
        return docs.stream().map(this::toVO).toList();
    }

    @Override
    public void deleteByRequirement(Long requirementId) {
        requirementDocumentMapper.delete(new LambdaQueryWrapper<RequirementDocument>()
                .eq(RequirementDocument::getRequirementId, requirementId));
    }

    // ===================== 会议纪要池 =====================

    @Override
    public List<RequirementDocumentVO> listUnboundMinutes() {
        List<RequirementDocument> docs = requirementDocumentMapper.selectList(
                new LambdaQueryWrapper<RequirementDocument>()
                        .eq(RequirementDocument::getUserId, UserContextHolder.requireUserId())
                        .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                        .isNull(RequirementDocument::getRequirementId)
                        .orderByDesc(RequirementDocument::getDocumentDate)
                        .orderByDesc(RequirementDocument::getId));
        return docs.stream().map(this::toVO).toList();
    }

    @Override
    public RequirementDocumentVO upsertPushedMinute(Long userId, MeetingMinutesSaveReq req, LocalDate defaultDate) {
        String url = req.getUrl().trim();
        String title = req.getTitle().trim();
        String urlHash = sha256(url);
        RequirementDocument existing = findPushedMinute(userId, url, title, req.getMeetingDate());
        if (existing == null) {
            RequirementDocument doc = new RequirementDocument();
            doc.setUserId(userId);
            doc.setRequirementId(null);
            doc.setType(RequirementDocumentType.MEETING.getValue());
            doc.setTitle(title);
            doc.setUrl(url);
            doc.setUrlHash(urlHash);
            doc.setDocumentDate(req.getMeetingDate() != null ? req.getMeetingDate() : defaultDate);
            try {
                requirementDocumentMapper.insert(doc);
            } catch (DuplicateKeyException e) {
                // 并发同时推送同一份纪要：唯一索引拦下，回退为更新已存在的那条
                RequirementDocument raced = requirementDocumentMapper.selectOne(
                        new LambdaQueryWrapper<RequirementDocument>()
                                .eq(RequirementDocument::getUserId, userId)
                                .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                                .eq(RequirementDocument::getUrlHash, urlHash)
                                .last("LIMIT 1"));
                if (raced == null) {
                    throw e;
                }
                return updatePushedMinute(raced, title, req.getMeetingDate());
            }
            log.info("会议纪要推送入库: userId={}, docId={}, title={}", userId, doc.getId(), doc.getTitle());
            return toVO(doc);
        }
        return updatePushedMinute(existing, title, req.getMeetingDate());
    }

    /** 幂等更新：标题以最新推送为准（用户要求：文档名变了用新名字），日期带则更新；绑定关系不动 */
    private RequirementDocumentVO updatePushedMinute(RequirementDocument existing, String title, LocalDate meetingDate) {
        existing.setTitle(title);
        if (meetingDate != null) {
            existing.setDocumentDate(meetingDate);
        }
        requirementDocumentMapper.updateById(existing);
        log.info("会议纪要推送幂等更新: userId={}, docId={}, title={}", existing.getUserId(), existing.getId(), title);
        return toVO(existing);
    }

    /**
     * 找这次推送对应的已有纪要：URL 即唯一标识——同 URL 重复推送一律更新原记录（标题用最新的）；
     * URL 没命中时，再按「同标题 + 同日期」兼容企微链接被重新生成的情况。命中后保留其需求/会议绑定。
     */
    private RequirementDocument findPushedMinute(Long userId, String url, String title, LocalDate meetingDate) {
        RequirementDocument byUrl = requirementDocumentMapper.selectOne(
                new LambdaQueryWrapper<RequirementDocument>()
                        .eq(RequirementDocument::getUserId, userId)
                        .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                        .eq(RequirementDocument::getUrl, url)
                        .orderByDesc(RequirementDocument::getId)
                        .last("LIMIT 1"));
        if (byUrl != null) {
            return byUrl;
        }
        LambdaQueryWrapper<RequirementDocument> byTitle = new LambdaQueryWrapper<RequirementDocument>()
                .eq(RequirementDocument::getUserId, userId)
                .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                .eq(RequirementDocument::getTitle, title);
        if (meetingDate != null) {
            byTitle.eq(RequirementDocument::getDocumentDate, meetingDate);
        }
        return requirementDocumentMapper.selectOne(byTitle.orderByDesc(RequirementDocument::getId).last("LIMIT 1"));
    }

    /** URL 的 SHA-256 十六进制串（唯一索引与并发兜底用） */
    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算 URL 哈希失败", e);
        }
    }

    @Override
    public void bindMinute(Long documentId, Long requirementId) {
        RequirementDocument doc = loadOwnedMinute(documentId);
        requirementService.checkOwned(requirementId);
        doc.setRequirementId(requirementId);
        requirementDocumentMapper.updateById(doc);
    }

    @Override
    public void unbindMinute(Long documentId) {
        RequirementDocument doc = loadOwnedMinute(documentId);
        doc.setRequirementId(null);
        requirementDocumentMapper.updateById(doc);
    }

    @Override
    public void updateMinuteTitle(Long documentId, String title) {
        RequirementDocument doc = loadOwnedMinute(documentId);
        doc.setTitle(title.trim());
        requirementDocumentMapper.updateById(doc);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RequirementVO createRequirementAndBindMinute(Long documentId, MeetingMinutesQuickCreateReq req) {
        RequirementDocument doc = loadOwnedMinute(documentId);
        // 复用需求创建：标题唯一、分类归属校验、初始状态讨论中
        RequirementCreateReq createReq = new RequirementCreateReq();
        createReq.setTitle(req.getTitle().trim());
        createReq.setCategoryId(req.getCategoryId());
        createReq.setSubCategoryId(req.getSubCategoryId());
        // 首次需求时间 = 纪要的会议日期（需求在会议上首次提出），而非创建当天
        createReq.setFirstDemandDate(doc.getDocumentDate() != null ? doc.getDocumentDate() : LocalDate.now());
        RequirementVO created = requirementService.create(createReq);
        doc.setRequirementId(created.getId());
        requirementDocumentMapper.updateById(doc);
        log.info("会议纪要快捷新建需求并绑定: docId={}, requirementId={}", documentId, created.getId());
        return created;
    }

    /** 加载当前用户的会议纪要（type=3），越权/不存在/类型不符统一 404 */
    private RequirementDocument loadOwnedMinute(Long documentId) {
        RequirementDocument doc = loadOwned(documentId);
        if (!RequirementDocumentType.MEETING.getValue().equals(doc.getType())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        return doc;
    }

    // ===================== 辅助 =====================

    /** 加载当前用户的文档，越权/不存在抛 404 */
    private RequirementDocument loadOwned(Long documentId) {
        RequirementDocument doc = requirementDocumentMapper.selectById(documentId);
        if (doc == null || !UserContextHolder.requireUserId().equals(doc.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "需求文档不存在或无权访问");
        }
        return doc;
    }

    @Override
    public RequirementDocument getMinuteForUser(Long userId, Long documentId) {
        RequirementDocument doc = requirementDocumentMapper.selectById(documentId);
        if (doc == null || !userId.equals(doc.getUserId())
                || !RequirementDocumentType.MEETING.getValue().equals(doc.getType())) {
            return null;
        }
        return doc;
    }

    @Override
    public void linkMeeting(Long userId, Long documentId, Long meetingId) {
        RequirementDocument doc = getMinuteForUser(userId, documentId);
        if (doc == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        doc.setMeetingId(meetingId);
        requirementDocumentMapper.updateById(doc);
        log.info("会议纪要关联会议: userId={}, docId={}, meetingId={}", userId, documentId, meetingId);
    }

    @Override
    public void unlinkMeeting(Long userId, Long documentId) {
        RequirementDocument doc = getMinuteForUser(userId, documentId);
        if (doc == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议纪要不存在或无权访问");
        }
        // 解绑是把列置空：updateById 会跳过 null 字段，必须用 UpdateWrapper 显式 set
        requirementDocumentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RequirementDocument>()
                .eq(RequirementDocument::getId, documentId)
                .set(RequirementDocument::getMeetingId, null));
        log.info("会议纪要解除关联会议: userId={}, docId={}", userId, documentId);
    }

    @Override
    public List<RequirementDocument> listUnlinkedMinutesOn(Long userId, LocalDate date) {
        return requirementDocumentMapper.selectList(new LambdaQueryWrapper<RequirementDocument>()
                .eq(RequirementDocument::getUserId, userId)
                .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                .eq(RequirementDocument::getDocumentDate, date)
                .isNull(RequirementDocument::getMeetingId));
    }

    @Override
    public List<RequirementDocumentVO> listMinutesCollectedOn(Long userId, LocalDate date) {
        return requirementDocumentMapper.selectList(new LambdaQueryWrapper<RequirementDocument>()
                        .eq(RequirementDocument::getUserId, userId)
                        .eq(RequirementDocument::getType, RequirementDocumentType.MEETING.getValue())
                        .ge(RequirementDocument::getCreatedAt, date.atStartOfDay())
                        .lt(RequirementDocument::getCreatedAt, date.plusDays(1).atStartOfDay())
                        .orderByDesc(RequirementDocument::getId))
                .stream().map(this::toVO).toList();
    }

    private RequirementDocumentVO toVO(RequirementDocument doc) {
        return RequirementDocumentVO.builder()
                .id(doc.getId())
                .requirementId(doc.getRequirementId())
                .meetingId(doc.getMeetingId())
                .type(doc.getType())
                .title(doc.getTitle())
                .url(doc.getUrl())
                .documentDate(doc.getDocumentDate())
                .createdAt(doc.getCreatedAt())
                .updatedAt(doc.getUpdatedAt())
                .build();
    }
}
