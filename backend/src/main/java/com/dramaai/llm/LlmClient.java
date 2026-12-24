package com.dramaai.llm;

import java.util.List;

public interface LlmClient {
    String splitToShots(String novelText, String styleAnchor, String characterAnchor);

    String repairSingleShot(ShotDraftDTO oldShot, List<ValidationError> errors,
                            String styleAnchor, String characterAnchor);
}
