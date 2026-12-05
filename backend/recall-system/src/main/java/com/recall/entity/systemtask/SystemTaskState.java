package com.recall.entity.systemtask;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.recall.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 系统任务开关（同用户同任务唯一，缺省视为启用）。
 *
 * @author recall
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("system_task_states")
public class SystemTaskState extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 任务标识（SystemTaskKey 枚举名） */
    private String taskKey;

    /** 是否启用: false停用 true启用 */
    private Boolean enabled;
}
