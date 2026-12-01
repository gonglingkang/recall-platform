package com.recall.service.oa.event;

import java.time.LocalDate;

/**
 * 个人日报/请假变更事件。
 * <p>
 * 日报或请假被用户保存/删除后发布，OA 自动同步监听器消费（auto_sync 开启时同步当天）。
 * 监听侧使用 @TransactionalEventListener(AFTER_COMMIT) 保证读到已提交数据；
 * 发布时无事务（请假保存为单条写）则立即消费。
 * <p>
 * 仅代表用户操作：OA 考勤识别出的请假入库不发布本事件，由识别方统一触发同步。
 *
 * @param userId 用户
 * @param date   变更日期
 * @author recall
 */
public record DailyChangedEvent(Long userId, LocalDate date) {
}
