package com.dramaai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.dramaai.enums.StepType;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@TableName("gen_task_log")
public class GenTaskLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private StepType stepType;
    private String externalTaskId;
    private String status;
    private Boolean isReused;
    private Long costMs;
    private String errorMsg;
    private LocalDateTime createdAt;
}
