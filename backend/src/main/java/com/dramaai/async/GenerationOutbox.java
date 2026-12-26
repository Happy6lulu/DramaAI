package com.dramaai.async;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(GenerationOutbox.class);
    private final GenerationTaskStore store;
    private final TaskPublisher publisher;

    GenerationOutbox(GenerationTaskStore store, TaskPublisher publisher) {
        this.store = store;
        this.publisher = publisher;
    }

    @Scheduled(fixedDelay = 300)
    void dispatch() {
        for (TaskMessage message : store.ready()) {
            boolean sent = false;
            try {
                publisher.publish(message);
                sent = true;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                LOG.warn("Media step {} publish pending ({})", message.key(), exception.getClass().getSimpleName());
            }
            store.dispatched(message, sent);
        }
    }
}
