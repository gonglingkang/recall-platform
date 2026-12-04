package com.recall.entity.oa;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.recall.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * OA 绩效面谈自动填写记录。
 * <p>
 * 同用户同待办标题唯一：已暂存过的面谈不再重复填写与通知。
 *
 * @author recall
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_performance_interviews")
public class OaPerformanceInterview extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** OA 待办标题（唯一标识） */
    private String title;

    /** 考核期 YYYY-MM（取自表单详情，不取标题日期） */
    private String period;

    /** 状态：0已发现 1已暂存 2失败 */
    private Integer status;

    /** 填写内容（四段） */
    private String content;

    private String errorMsg;

    private LocalDateTime filledAt;
}
