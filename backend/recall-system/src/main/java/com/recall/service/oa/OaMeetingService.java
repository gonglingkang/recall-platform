package com.recall.service.oa;

import com.recall.entity.oa.OaMeeting;
import com.recall.vo.oa.OaMeetingVO;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * OA 待开会议 Service。
 * <p>
 * 数据来自 OA 门户「待办工作」里的会议（每天定时同步，也可在页面手动刷新），
 * 同用户同一 OA 会议唯一；会议开完会从 OA 待办消失，平台保留记录。
 * 本 Service 是 OaMeetingMapper 的唯一归属方。
 *
 * @author recall
 */
public interface OaMeetingService {

    /**
     * 查询当前用户的会议（开始时间升序）。
     *
     * @param includeFinished true=包含已结束的会议；false=只看未结束的
     * @return 会议视图列表
     */
    List<OaMeetingVO> list(boolean includeFinished);

    /**
     * 同步写入一批会议（同用户同 oaKey 存在则覆盖，否则新建）。
     *
     * @param userId   用户
     * @param meetings 本次从 OA 抓到的会议
     * @return 写入条数
     */
    int upsertAll(Long userId, List<MeetingData> meetings);

    /**
     * 把「之前同步过、这次 OA 待办里已经没有、且尚未开始」的会议标记为已取消。
     * <p>
     * 会议在 OA 取消后会从待办里消失；已经开始的会议不在判定范围内（正常结束后也算消失）。
     *
     * @param userId      用户
     * @param presentKeys 本次 OA 待办里仍然存在的会议 oaKey（为空表示待办里没有会议）
     * @param now         当前时间
     * @return 标记为已取消的条数
     */
    int markCancelledMissing(Long userId, Collection<String> presentKeys, LocalDateTime now);

    /**
     * 手动把一场会议标记为已取消（会议临时取消、OA 还没同步到时的即时标记）。
     * <p>不存在或越权统一抛 404；手动取消后不会被后续同步重置回正常。
     *
     * @param id 会议 ID
     */
    void cancel(Long id);

    /**
     * 查询即将开始、未取消、还没生成待办的会议（供自动生成会议待办用）。
     *
     * @param userId 用户
     * @param from   时间下界（通常为当前时间，已开始的不再补待办）
     * @param to     时间上界（当天结束）
     * @return 待生成待办的会议（Service 间内部调用，不透传前端）
     */
    List<OaMeeting> listTodoCandidates(Long userId, LocalDateTime from, LocalDateTime to);

    /**
     * 记录会议自动生成的待办 ID。
     *
     * @param meetingId 会议 ID
     * @param todoId    待办 ID
     */
    void bindTodo(Long meetingId, Long todoId);

    /**
     * 查询某天开始的正常会议（会议纪要关联自动匹配、手动选择用）。
     *
     * @param userId 用户
     * @param date   日期
     * @return 会议视图列表（开始时间升序）
     */
    List<OaMeetingVO> listByStartDate(Long userId, LocalDate date);

    /**
     * 查询某天开始的全部会议（含已取消，供晚间回顾统计）。
     *
     * @param userId 用户
     * @param date   日期
     * @return 会议视图列表（开始时间升序）
     */
    List<OaMeetingVO> listAllByStartDate(Long userId, LocalDate date);

    /**
     * 查询指定用户的会议；不存在或不属于该用户返回 null。
     *
     * @param userId 用户
     * @param id     会议 ID
     * @return 会议实体；不存在返回 null
     */
    OaMeeting getForUser(Long userId, Long id);

    /**
     * 删除一条会议，不存在或越权统一抛 404。
     *
     * @param id 会议 ID
     */
    void delete(Long id);

    /**
     * 从 OA 抓到的一条会议（服务层数据对象，不透传浏览器客户端类型）。
     *
     * @param oaKey     OA 侧唯一标识
     * @param title     会议主题
     * @param startTime 开始时间
     * @param endTime   结束时间
     * @param location  会议地点
     * @param organizer 发起人
     * @param host      主持人
     * @param recorder  记录人
     * @param attendees 与会人员（换行分隔）
     * @param category  会议分类
     * @param content   会议正文摘要
     * @param docUrl    正文中的外部文档链接
     * @param oaUrl     OA 详情页链接
     */
    record MeetingData(String oaKey, String title, LocalDateTime startTime, LocalDateTime endTime,
                       String location, String organizer, String host, String recorder,
                       String attendees, String category, String content, String docUrl, String oaUrl) {
    }
}
