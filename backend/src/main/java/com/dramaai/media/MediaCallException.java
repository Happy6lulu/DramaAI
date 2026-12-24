package com.dramaai.media;

import lombok.Getter;

@Getter
public class MediaCallException extends RuntimeException {
    private final String externalTaskId;

    public MediaCallException(String message, String externalTaskId) {
        super(message);
        this.externalTaskId = externalTaskId;
    }
}
