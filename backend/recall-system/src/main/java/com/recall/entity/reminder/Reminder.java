package com.recall.entity.reminder;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.recall.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 今日提醒实体。
 * <p>
 * 「今天要做什么」由规则生成：会议、待办、OA 工时截止、日报未写、考勤异常等。
 * 同一天同一来源（source_key）只存一条，避免重复打扰。
 *
 * @author recall
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("reminders")
public class Reminder extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 提醒所属日期 */
    private LocalDate remindDate;

    /** 类型：MEETING/TODO/OA_DEADLINE/DAILY_REPORT/ATTENDANCE */
    private String type;

    /** 来源键（同一天同一件事只提醒一次） */
    private String sourceKey;

    private String title;

    private String detail;

    /** 关联截止时间（排序用） */
    private LocalDateTime dueAt;

    /** 级别：0提示 1普通 2紧急 */
    private Integer level;

    /** 状态：0未读 1已读 2今日忽略 3完成 */
    private Integer status;
}
