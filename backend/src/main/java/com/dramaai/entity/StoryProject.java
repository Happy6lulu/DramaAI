package com.dramaai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.dramaai.enums.ProjectStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@TableName("story_project")
public class StoryProject {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String novelText;
    private String styleAnchor;
    private String characterAnchor;
    private ProjectStatus status;
    private String finalVideoUrl;
    private Long totalDurationMs;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
