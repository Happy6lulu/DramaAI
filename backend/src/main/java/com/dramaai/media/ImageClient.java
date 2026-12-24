package com.dramaai.media;

public interface ImageClient {
    ImageAsset generate(ShotMediaContext shot, String anchoredPrompt);

    record ImageAsset(String assetUrl, String externalTaskId, long costMs) {
    }
}
