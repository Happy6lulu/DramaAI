package com.dramaai.llm;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("dramaai.storyboard")
public record StoryboardProperties(@Min(1) int minShots, @Min(1) int maxShots,
                                   @Min(1) int narrationMinLen, @Min(1) @Max(300) int narrationMaxLen,
                                   @Min(0) int maxRepairRounds, boolean enableFallback) {
    public StoryboardProperties {
        if (minShots > maxShots || narrationMinLen > narrationMaxLen) {
            throw new IllegalArgumentException("Storyboard minimums must not exceed their maximums");
        }
    }
}
