package com.dramaai.media;

import java.nio.file.Path;

public interface ImageClient {
    Path generate(String imagePrompt, String styleAnchor, String characterAnchor);
}
