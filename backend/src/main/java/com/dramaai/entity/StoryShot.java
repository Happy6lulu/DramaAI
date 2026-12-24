package com.dramaai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.dramaai.enums.ShotStatus;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@TableName(value = "story_shot", autoResultMap = true)
public class StoryShot {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer shotIndex;
    private String narrationText;
    private String imagePrompt;
    private String cameraMotion;
    private String audioUrl;
    private Long audioDurationMs;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode subtitleJson;

    private String imageUrl;
    private String videoUrl;
    private Integer version;
    private ShotStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
