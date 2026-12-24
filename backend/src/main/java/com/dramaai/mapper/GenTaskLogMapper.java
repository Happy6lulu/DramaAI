package com.dramaai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dramaai.dto.StepMetrics;
import com.dramaai.entity.GenTaskLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface GenTaskLogMapper extends BaseMapper<GenTaskLog> {
    @Select("""
            SELECT step_type,
                   COUNT(*) AS total_count,
                   SUM(CASE WHEN is_reused = 0 THEN 1 ELSE 0 END) AS executed_count,
                   SUM(CASE WHEN is_reused = 1 THEN 1 ELSE 0 END) AS reused_count,
                   SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) AS failed_count,
                   SUM(cost_ms) AS total_cost_ms,
                   SUM(CASE WHEN is_reused = 1 THEN 1 ELSE 0 END) / COUNT(*) AS reuse_rate
            FROM gen_task_log
            WHERE project_id = #{projectId}
            GROUP BY step_type
            ORDER BY step_type
            """)
    List<StepMetrics> selectMetrics(@Param("projectId") long projectId);
}
