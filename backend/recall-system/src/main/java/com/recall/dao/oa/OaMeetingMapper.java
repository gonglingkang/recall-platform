package com.recall.dao.oa;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.recall.entity.oa.OaMeeting;
import org.apache.ibatis.annotations.Mapper;

/**
 * OA 待开会议 Mapper（归属 OaMeetingService）。
 *
 * @author recall
 */
@Mapper
public interface OaMeetingMapper extends BaseMapper<OaMeeting> {
}
