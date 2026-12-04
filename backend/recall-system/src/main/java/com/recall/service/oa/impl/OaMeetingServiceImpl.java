package com.recall.service.oa.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.dao.oa.OaMeetingMapper;
import com.recall.entity.oa.OaMeeting;
import com.recall.entity.todo.Todo;
import com.recall.enums.TodoStatus;
import com.recall.service.oa.OaMeetingService;
import com.recall.service.todo.TodoService;
import com.recall.vo.oa.OaMeetingVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * OA 待开会议 Service 实现。
 * <p>
 * 持有 OaMeetingMapper（唯一归属）。同步为覆盖式刷新：OA 里改过的主题/时间/地点等每次同步都会更新。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaMeetingServiceImpl implements OaMeetingService {

    private static final int STATUS_NORMAL = 0;
    private static final int STATUS_CANCELLED = 1;

    private final OaMeetingMapper oaMeetingMapper;
    private final TodoService todoService;

    @Override
    public List<OaMeetingVO> list(boolean includeFinished) {
        Long userId = UserContextHolder.requireUserId();
        LocalDateTime now = LocalDateTime.now();
        return oaMeetingMapper.selectList(new LambdaQueryWrapper<OaMeeting>()
                        .eq(OaMeeting::getUserId, userId)
                        .ge(!includeFinished, OaMeeting::getEndTime, now)
                        .orderByAsc(OaMeeting::getStartTime))
                .stream().map(m -> toVO(m, now)).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int upsertAll(Long userId, List<MeetingData> meetings) {
        if (meetings == null || meetings.isEmpty()) {
            return 0;
        }
        LocalDateTime syncedAt = LocalDateTime.now();
        for (MeetingData m : meetings) {
            OaMeeting existing = oaMeetingMapper.selectOne(new LambdaQueryWrapper<OaMeeting>()
                    .eq(OaMeeting::getUserId, userId)
                    .eq(OaMeeting::getOaKey, m.oaKey()));
            if (existing == null) {
                OaMeeting row = new OaMeeting();
                row.setUserId(userId);
                row.setOaKey(m.oaKey());
                applyFields(row, m);
                row.setStatus(STATUS_NORMAL);
                row.setSyncedAt(syncedAt);
                oaMeetingMapper.insert(row);
            } else {
                // 覆盖式刷新：OA 里删掉的信息也要跟着置空，故逐字段 set 而不是 updateById（后者跳过 null）
                oaMeetingMapper.update(null, new LambdaUpdateWrapper<OaMeeting>()
                        .eq(OaMeeting::getId, existing.getId())
                        .set(OaMeeting::getTitle, fit(m.title(), 300))
                        .set(OaMeeting::getStartTime, m.startTime())
                        .set(OaMeeting::getEndTime, m.endTime())
                        .set(OaMeeting::getLocation, fit(m.location(), 300))
                        .set(OaMeeting::getOrganizer, fit(m.organizer(), 100))
                        .set(OaMeeting::getHost, fit(m.host(), 100))
                        .set(OaMeeting::getRecorder, fit(m.recorder(), 100))
                        .set(OaMeeting::getAttendees, m.attendees())
                        .set(OaMeeting::getCategory, fit(m.category(), 100))
                        .set(OaMeeting::getContent, m.content())
                        .set(OaMeeting::getDocUrl, fit(m.docUrl(), 1000))
                        .set(OaMeeting::getOaUrl, fit(m.oaUrl(), 1000))
                        .set(OaMeeting::getSyncedAt, syncedAt));
            }
        }
        log.info("OA 会议同步写入: userId={}, count={}", userId, meetings.size());
        return meetings.size();
    }

    @Override
    public void cancel(Long id) {
        Long userId = UserContextHolder.requireUserId();
        OaMeeting row = oaMeetingMapper.selectById(id);
        if (row == null || !userId.equals(row.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议不存在或无权访问");
        }
        if (Integer.valueOf(STATUS_CANCELLED).equals(row.getStatus())) {
            return;
        }
        // 会议取消后，当天自动生成的待办也一并清掉（还没做的才删，已完成的保留）
        deleteAutoTodo(userId, row.getTodoId(), row.getTodoId() != null);
        // 手动取消是用户的明确判断：之后同步即使会议还在 OA 待办里，也不再改回正常
        oaMeetingMapper.update(null, new LambdaUpdateWrapper<OaMeeting>()
                .eq(OaMeeting::getId, id)
                .set(OaMeeting::getStatus, STATUS_CANCELLED)
                .set(OaMeeting::getTodoId, null));
        log.info("手动取消会议: userId={}, id={}", userId, id);
    }

    @Override
    public List<OaMeeting> listTodoCandidates(Long userId, LocalDateTime from, LocalDateTime to) {
        return oaMeetingMapper.selectList(new LambdaQueryWrapper<OaMeeting>()
                .eq(OaMeeting::getUserId, userId)
                .eq(OaMeeting::getStatus, STATUS_NORMAL)
                .isNull(OaMeeting::getTodoId)
                .ge(OaMeeting::getStartTime, from)
                .lt(OaMeeting::getStartTime, to)
                .orderByAsc(OaMeeting::getStartTime));
    }

    @Override
    public void bindTodo(Long meetingId, Long todoId) {
        oaMeetingMapper.update(null, new LambdaUpdateWrapper<OaMeeting>()
                .eq(OaMeeting::getId, meetingId)
                .set(OaMeeting::getTodoId, todoId));
    }

    @Override
    public List<OaMeetingVO> listByStartDate(Long userId, LocalDate date) {
        LocalDateTime now = LocalDateTime.now();
        return oaMeetingMapper.selectList(new LambdaQueryWrapper<OaMeeting>()
                        .eq(OaMeeting::getUserId, userId)
                        .eq(OaMeeting::getStatus, STATUS_NORMAL)
                        .ge(OaMeeting::getStartTime, date.atStartOfDay())
                        .lt(OaMeeting::getStartTime, date.plusDays(1).atStartOfDay())
                        .orderByAsc(OaMeeting::getStartTime))
                .stream().map(m -> toVO(m, now)).toList();
    }

    @Override
    public List<OaMeetingVO> listAllByStartDate(Long userId, LocalDate date) {
        LocalDateTime now = LocalDateTime.now();
        return oaMeetingMapper.selectList(new LambdaQueryWrapper<OaMeeting>()
                        .eq(OaMeeting::getUserId, userId)
                        .ge(OaMeeting::getStartTime, date.atStartOfDay())
                        .lt(OaMeeting::getStartTime, date.plusDays(1).atStartOfDay())
                        .orderByAsc(OaMeeting::getStartTime))
                .stream().map(m -> toVO(m, now)).toList();
    }

    @Override
    public OaMeeting getForUser(Long userId, Long id) {
        OaMeeting row = oaMeetingMapper.selectById(id);
        return row == null || !userId.equals(row.getUserId()) ? null : row;
    }

    /**
     * 删除会议自动生成的待办；待办可能已被用户删除，删除失败只记日志。
     *
     * @param onlyIfPending true=只删还没完成的（已完成的不动）
     */
    private void deleteAutoTodo(Long userId, Long todoId, boolean onlyIfPending) {
        if (todoId == null) {
            return;
        }
        try {
            if (onlyIfPending) {
                Todo todo = todoService.findByIdForUser(userId, todoId);
                if (todo == null || !TodoStatus.PENDING.getValue().equals(todo.getStatus())) {
                    return;
                }
            }
            todoService.deleteForUser(userId, todoId);
        } catch (Exception e) {
            log.info("清理会议自动待办失败（可能已被删除）: userId={}, todoId={}, msg={}", userId, todoId, e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int markCancelledMissing(Long userId, Collection<String> presentKeys, LocalDateTime now) {
        LambdaQueryWrapper<OaMeeting> query = new LambdaQueryWrapper<OaMeeting>()
                .eq(OaMeeting::getUserId, userId)
                .eq(OaMeeting::getStatus, STATUS_NORMAL)
                .gt(OaMeeting::getStartTime, now);
        if (presentKeys != null && !presentKeys.isEmpty()) {
            query.notIn(OaMeeting::getOaKey, presentKeys);
        }
        List<OaMeeting> missing = oaMeetingMapper.selectList(query);
        for (OaMeeting m : missing) {
            oaMeetingMapper.update(null, new LambdaUpdateWrapper<OaMeeting>()
                    .eq(OaMeeting::getId, m.getId())
                    .set(OaMeeting::getStatus, STATUS_CANCELLED)
                    .set(OaMeeting::getTodoId, null));
            // 会议取消了，当天自动生成的待办也清掉（只删还没完成的）
            deleteAutoTodo(userId, m.getTodoId(), true);
        }
        if (!missing.isEmpty()) {
            log.info("OA 会议标记为已取消: userId={}, count={}", userId, missing.size());
        }
        return missing.size();
    }

    @Override
    public void delete(Long id) {
        Long userId = UserContextHolder.requireUserId();
        OaMeeting row = oaMeetingMapper.selectById(id);
        if (row == null || !userId.equals(row.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会议不存在或无权访问");
        }
        oaMeetingMapper.deleteById(id);
        log.info("删除OA会议: userId={}, id={}", userId, id);
    }

    private static void applyFields(OaMeeting row, MeetingData m) {
        row.setTitle(fit(m.title(), 300));
        row.setStartTime(m.startTime());
        row.setEndTime(m.endTime());
        row.setLocation(fit(m.location(), 300));
        row.setOrganizer(fit(m.organizer(), 100));
        row.setHost(fit(m.host(), 100));
        row.setRecorder(fit(m.recorder(), 100));
        row.setAttendees(m.attendees());
        row.setCategory(fit(m.category(), 100));
        row.setContent(m.content());
        row.setDocUrl(fit(m.docUrl(), 1000));
        row.setOaUrl(fit(m.oaUrl(), 1000));
    }

    /** 按列宽兜底截断：OA 详情页标签取值不稳时可能带出整段文字，不能让入库失败 */
    private static String fit(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static OaMeetingVO toVO(OaMeeting m, LocalDateTime now) {
        OaMeetingVO vo = new OaMeetingVO();
        vo.setId(m.getId());
        vo.setTitle(m.getTitle());
        vo.setStartTime(m.getStartTime());
        vo.setEndTime(m.getEndTime());
        vo.setLocation(m.getLocation());
        vo.setOrganizer(m.getOrganizer());
        vo.setHost(m.getHost());
        vo.setRecorder(m.getRecorder());
        vo.setAttendees(m.getAttendees());
        int status = m.getStatus() == null ? STATUS_NORMAL : m.getStatus();
        vo.setStatus(status);
        vo.setStatusName(status == STATUS_CANCELLED ? "已取消" : "正常");
        vo.setTodoId(m.getTodoId());
        vo.setCategory(m.getCategory());
        vo.setContent(m.getContent());
        vo.setDocUrl(m.getDocUrl());
        vo.setOaUrl(m.getOaUrl());
        vo.setFinished(m.getEndTime() != null && m.getEndTime().isBefore(now));
        return vo;
    }
}
