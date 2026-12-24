package com.dramaai;

import com.dramaai.llm.LlmProperties;
import com.dramaai.llm.StoryboardProperties;
import com.dramaai.media.MediaProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({LlmProperties.class, StoryboardProperties.class, MediaProperties.class})
public class DramaAiApplication {
    public static void main(String[] args) {
        SpringApplication.run(DramaAiApplication.class, args);
    }
}
