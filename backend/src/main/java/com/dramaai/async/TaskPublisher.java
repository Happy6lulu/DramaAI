package com.dramaai.async;

interface TaskPublisher {
    void publish(TaskMessage message) throws Exception;
}
