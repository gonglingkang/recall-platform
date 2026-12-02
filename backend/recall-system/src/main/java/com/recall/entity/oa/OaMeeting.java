package com.recall.entity.oa;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.recall.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * OA 待开会议实体（每天从 OA 门户「待办工作」里的会议抓取）。
 * <p>
 * 同用户同一 OA 会议（oa_key）唯一；会议开完会从 OA 待办消失，平台保留记录。
 *
 * @author recall
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_meetings")
public class OaMeeting extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** OA 侧唯一标识（待办事项 ID；取不到时为 标题@开始时间） */
    private String oaKey;

    /** 会议主题 */
    private String title;

    /** 开始时间 */
    private LocalDateTime startTime;

    /** 结束时间 */
    private LocalDateTime endTime;

    /** 会议地点 */
    private String location;

    /** 发起人 */
    private String organizer;

    /** 主持人 */
    private String host;

    /** 记录人 */
    private String recorder;

    /** 与会人员（换行分隔） */
    private String attendees;

    /** 会议状态：0正常 1已取消（会议在 OA 待办里消失且尚未开始时判定为取消） */
    private Integer status;

    /** 会议当天自动生成的待办 ID（未生成/已清理为 null） */
    private Long todoId;

    /** 会议分类（普通会议等） */
    private String category;

    /** 会议正文摘要（详情页，可含文档链接） */
    private String content;

    /** 正文中的外部文档链接 */
    private String docUrl;

    /** OA 详情页链接 */
    private String oaUrl;

    /** 最近一次从 OA 同步的时间 */
    private LocalDateTime syncedAt;
}
