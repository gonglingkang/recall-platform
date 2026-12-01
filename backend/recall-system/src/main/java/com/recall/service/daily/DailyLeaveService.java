package com.recall.service.daily;

import com.recall.dto.daily.DailyLeaveSaveReq;
import com.recall.entity.daily.DailyLeaveRecord;
import com.recall.vo.daily.DailyLeaveVO;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 日报请假记录 Service。
 * <p>
 * 请假是个人日报的纯记录（无审批流，审批以 OA 为准），一天一条，支持全天/半天。
 * 核心约束：
 * <ul>
 *   <li>所有查询/操作强制按当前用户 userId 过滤（数据隔离）。</li>
 *   <li>leave_date 不可为未来（复用日报 4601）。</li>
 *   <li>保存为 upsert：同用户同日期不存在则建，存在则覆盖。</li>
 *   <li>oa_synced_at 为空表示该天请假还没写进 OA 工时，由 OA 考勤定时任务每日重试直到成功。</li>
 * </ul>
 * <p>
 * 本 Service 是 DailyLeaveRecordMapper 的唯一归属方，
 * 日报详情组装请假信息经本 Service 暴露的方法完成。
 *
 * @author recall
 */
public interface DailyLeaveService {

    /**
     * 保存（upsert）当前用户指定日期的请假记录：不存在则建，存在则覆盖。
     * <p>
     * 校验：date 不可为未来（4601）；请假类型/时段数字码不合法（4603）。
     * 保存后发布日报变更事件（OA 自动同步监听消费）。
     *
     * @param date 请假日期 YYYY-MM-DD
     * @param req  保存请求
     * @return 保存后的请假记录视图
     */
    DailyLeaveVO save(LocalDate date, DailyLeaveSaveReq req);

    /**
     * 保存（upsert）指定用户指定日期的请假记录（显式 userId，供 OA 考勤抓取等无请求上下文场景）。
     * <p>
     * OA 自动入库不覆盖手动记录：调用方需自行判断该天是否已有请假。
     * 不发布日报变更事件：OA 同步由调用方在释放 OA 用户锁后统一触发。
     *
     * @param userId 用户
     * @param date   请假日期
     * @param req    保存请求
     * @return 保存后的请假记录视图
     */
    DailyLeaveVO save(Long userId, LocalDate date, DailyLeaveSaveReq req);

    /**
     * 删除指定日期的请假记录（物理删除），不存在或越权抛 404。
     *
     * @param date 请假日期 YYYY-MM-DD
     */
    void delete(LocalDate date);

    /**
     * 查询当前用户某月的全部请假记录（按日期升序）。
     * <p>独立于日报存在：没写日报但请了假的天也会返回。
     *
     * @param month 月份 YYYY-MM
     * @return 请假记录视图列表
     */
    List<DailyLeaveVO> listByMonth(String month);

    /**
     * 查询当前用户指定日期的请假记录。
     *
     * @param date 请假日期
     * @return 请假记录实体；无请假返回 null
     */
    DailyLeaveRecord getByDate(LocalDate date);

    /**
     * 查询指定用户指定日期的请假记录（显式 userId，供 OA 考勤抓取等无请求上下文场景）。
     *
     * @param userId 用户
     * @param date   请假日期
     * @return 请假记录实体；无请假返回 null
     */
    DailyLeaveRecord getByDate(Long userId, LocalDate date);

    /**
     * 批量查询指定用户多天的请假记录（避免日报列表 N+1）。
     * <p>显式传 userId 以支持无请求上下文的异步场景（如 OA 同步线程）。
     *
     * @param userId 用户
     * @param dates  请假日期集合
     * @return 日期 -> 请假记录实体；无记录的日期不在 Map 中
     */
    Map<LocalDate, DailyLeaveRecord> mapByDates(Long userId, Collection<LocalDate> dates);

    /**
     * 查询指定用户某日期范围内尚未成功写入 OA 工时的请假日期（按日期升序）。
     * <p>显式传 userId 以支持无请求上下文的定时任务。
     *
     * @param userId 用户
     * @param start  起始日期（含）
     * @param end    结束日期（含）
     * @return 尚未写入 OA 的请假日期
     */
    List<LocalDate> listOaSyncPending(Long userId, LocalDate start, LocalDate end);

    /**
     * 标记请假已成功写入 OA 工时。
     * <p>
     * 按快照逐天精确匹配「日期 + 类型 + 时段」：同步进行期间请假被改过的（内容对不上）不标记，
     * 留给下次重试，避免 OA 里是旧值却被当成已写入。
     *
     * @param userId    用户
     * @param snapshots 同步时采用的请假快照（来自填写计划）
     */
    void markOaSynced(Long userId, Collection<LeaveSnapshot> snapshots);

    /**
     * 请假快照：同步计划采用的内容，供同步成功后按内容精确标记。
     *
     * @param leaveDate 请假日期
     * @param leaveType 请假类型数字码
     * @param period    请假时段数字码
     */
    record LeaveSnapshot(LocalDate leaveDate, Integer leaveType, Integer period) {
    }

    /**
     * 请假记录实体转 VO（补充类型/时段中文名称）。
     *
     * @param record 请假记录实体
     * @return 请假记录视图
     */
    DailyLeaveVO toVO(DailyLeaveRecord record);
}
