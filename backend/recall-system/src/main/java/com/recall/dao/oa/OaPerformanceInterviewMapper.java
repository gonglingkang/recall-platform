package com.recall.dao.oa;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.recall.entity.oa.OaPerformanceInterview;
import org.apache.ibatis.annotations.Mapper;

/**
 * OA 绩效面谈自动填写记录 Mapper（归属 OaPerformanceInterviewService）。
 *
 * @author recall
 */
@Mapper
public interface OaPerformanceInterviewMapper extends BaseMapper<OaPerformanceInterview> {
}
