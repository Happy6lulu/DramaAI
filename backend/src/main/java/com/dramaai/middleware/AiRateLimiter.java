package com.dramaai.middleware;

public interface AiRateLimiter {
    void awaitPermit(String operation);
}
