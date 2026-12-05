package com.recall.entity.systemtask;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.recall.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 系统任务执行记录（自动/手动，成功/失败）。
 *
 * @author recall
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("task_run_logs")
public class TaskRunLog extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 任务标识（SystemTaskKey 枚举名） */
    private String taskKey;

    /** 触发方式: 1自动 2手动 */
    private Integer triggerType;

    /** 状态: 1运行中 2成功 3失败 */
    private Integer status;

    /** 结果摘要/失败原因 */
    private String message;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;
}
