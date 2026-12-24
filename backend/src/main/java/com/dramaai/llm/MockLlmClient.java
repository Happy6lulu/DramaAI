package com.dramaai.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConditionalOnProperty(name = "dramaai.llm.provider", havingValue = "mock", matchIfMissing = true)
public class MockLlmClient implements LlmClient {
    private final ObjectMapper mapper;
    private final StoryboardProperties settings;
    private final LlmProperties.MockFault fault;
    private final ShotFallback fallback;

    public MockLlmClient(ObjectMapper mapper, StoryboardProperties settings, LlmProperties properties,
                         ShotFallback fallback) {
        this.mapper = mapper;
        this.settings = settings;
        this.fault = properties.mock().fault();
        this.fallback = fallback;
    }

    @Override
    public String splitToShots(String novelText, String styleAnchor, String characterAnchor) {
        String remaining = StoryboardText.trim(novelText);
        int paragraphs = remaining.split("\\R+").length;
        int targetLength = Math.min(220, settings.narrationMaxLen());
        int lengthBased = Math.ceilDiv(remaining.length(), targetLength);
        int desired = Math.clamp(Math.max(paragraphs, lengthBased), settings.minShots(), settings.maxShots());

        List<ShotDraftDTO> shots = new ArrayList<>();
        for (int index = 1; index <= desired && !remaining.isEmpty(); index++) {
            int budget = Math.ceilDiv(remaining.length(), desired - index + 1);
            int end = StoryboardText.preferredEnd(remaining, budget, budget / 2);
            if (end == 0) {
                end = remaining.offsetByCodePoints(0, 1);
            }
            String narration = fallback.fitNarration(remaining.substring(0, end));
            remaining = StoryboardText.trim(remaining.substring(end));
            if (index == desired && !remaining.isEmpty()) {
                narration = fallback.fitNarration(narration + remaining);
            }

            String prompt = "第 %d 镜，依据解说呈现人物动作与场景氛围".formatted(index);
            List<String> motions = ShotValidator.CAMERA_MOTIONS;
            shots.add(inject(new ShotDraftDTO(index, narration, prompt, motions.get((index - 1) % motions.size()))));
        }

        String json = serialize(shots);
        return switch (fault) {
            case WRAPPED_JSON, REPAIRABLE, UNREPAIRABLE -> "分镜草案如下：\n```json\n" + json + "\n```\n以上为本次草案。";
            case NONE -> json;
        };
    }

    @Override
    public String repairSingleShot(ShotDraftDTO oldShot, List<ValidationError> errors,
                                   String styleAnchor, String characterAnchor) {
        return serialize(fault == LlmProperties.MockFault.UNREPAIRABLE ? oldShot : fallback.apply(oldShot));
    }

    private ShotDraftDTO inject(ShotDraftDTO shot) {
        if (fault != LlmProperties.MockFault.REPAIRABLE && fault != LlmProperties.MockFault.UNREPAIRABLE) {
            return shot;
        }
        return switch (shot.shotIndex()) {
            case 2 -> new ShotDraftDTO(2, shot.narrationText() + "。" + "溢".repeat(settings.narrationMaxLen()),
                    shot.imagePrompt(), shot.cameraMotion());
            case 3 -> new ShotDraftDTO(3, shot.narrationText(), "", shot.cameraMotion());
            default -> shot;
        };
    }

    private String serialize(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new LlmCallException("Mock 分镜序列化失败");
        }
    }
}
