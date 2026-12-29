package com.dramaai.async;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(GenerationOutbox.class);
    private final GenerationTaskStore store;
    private final TaskPublisher publisher;
    private final TransactionTemplate transaction;

    GenerationOutbox(GenerationTaskStore store, TaskPublisher publisher, PlatformTransactionManager manager) {
        this.store = store;
        this.publisher = publisher;
        transaction = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelay = 300)
    void dispatch() {
        for (var dispatch : store.ready()) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            if (dispatch.parallel()) {
                transaction.executeWithoutResult(ignored -> {
                    if (store.lockDispatch(dispatch.message())) {
                        publish(dispatch);
                    }
                });
            } else {
                publish(dispatch);
            }
        }
    }

    private void publish(GenerationTaskStore.Dispatch dispatch) {
        if (dispatch.canceled()) {
            store.dispatched(dispatch, true);
            return;
        }
        TaskMessage message = dispatch.message();
        boolean sent = false;
        try {
            publisher.publish(message);
            sent = true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (Exception exception) {
            LOG.warn("Media step {} publish pending ({})", message.key(), exception.getClass().getSimpleName());
        }
        store.dispatched(dispatch, sent);
    }
}
