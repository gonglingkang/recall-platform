package com.recall.service.oa;

import com.recall.enums.OaSyncTriggerType;
import com.recall.vo.oa.OaSyncLogVO;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * OA 同步 Service。
 * <p>
 * 同步动作 = 用 Playwright 无头浏览器把整周日报/请假填进 OA「工时日填报」并「暂存待办」。
 * 单次 1-3 分钟，异步执行；同一用户同一周同时只允许一个任务（幂等）。
 * 动作边界：只暂存不提交，OA 端最终提交由用户人工完成。
 *
 * @author recall
 */
public interface OaSyncService {

    /**
     * 触发一次同步（异步执行）。
     * <p>
     * 校验：OA 配置完整（4801）、同周无进行中任务（4802）、仅本周/上周（4804）。
     *
     * @param userId      用户
     * @param anyDate     该周任一日期（用于定位平台周，周一为起始）
     * @param trigger     触发方式
     * @param onlyDates   仅同步这些日期（自动同步场景，不在 anyDate 所在周内的忽略）；null=整周重填（手动按钮兜底）
     * @param afterFinish 同步结束后的回调，入参为是否已成功暂存到 OA，在异步线程执行；可为 null。
     *                    未进入异步（无内容无需同步）或触发失败时不回调，由调用方按需接着处理后续批次
     * @return 同步日志视图（status=运行中）
     */
    OaSyncLogVO startSync(Long userId, LocalDate anyDate, OaSyncTriggerType trigger,
                          Collection<LocalDate> onlyDates, Consumer<Boolean> afterFinish);

    /**
     * 查询某周最新一条同步日志。
     * <p>
     * 截止时间每周固定：最新一条日志若没读到表单（失败在打开表单之前），沿用该周最近一次读到的截止时间，
     * 避免周栏的「待OA提交 / 已过截止」提醒随一次失败而消失。
     *
     * @param userId  用户
     * @param anyDate 该周任一日期
     * @return 最新日志；从未同步返回 null
     */
    OaSyncLogVO getStatus(Long userId, LocalDate anyDate);

    /**
     * 查询当前用户最近的同步日志（按开始时间倒序）。
     *
     * @param userId 用户
     * @param limit  条数
     * @return 日志列表
     */
    List<OaSyncLogVO> listLogs(Long userId, int limit);

    /**
     * 用户手动标记该周周报已在 OA 提交（OA 系统无回调，平台无法自动感知最终提交，
     * 由用户在 OA 提交后回平台告知；下一次同步的被动发现仍保留兜底）。
     * <p>
     * 写入一条 status=SUCCESS + oaSubmitted=true 的日志，复用已提交判定链：
     * 此后 startSync 抛 4805、前端隐藏同步按钮。仅限本周/上周（与同步范围一致），幂等。
     *
     * @param userId  用户
     * @param anyDate 该周任一日期
     * @return 新写入的日志视图；该周此前已标记过返回 null
     */
    OaSyncLogVO markSubmitted(Long userId, LocalDate anyDate);
}
