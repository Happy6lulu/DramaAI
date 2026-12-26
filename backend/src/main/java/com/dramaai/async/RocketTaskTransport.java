package com.dramaai.async;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class RocketTaskTransport implements TaskPublisher {
    private static final Logger LOG = LoggerFactory.getLogger(RocketTaskTransport.class);
    private final AsyncGeneration generation;
    private final DefaultMQProducer producer;
    private final DefaultMQPushConsumer consumer;
    private final String topic;
    private final int firstDelayLevel;

    RocketTaskTransport(AsyncGeneration generation,
                        @Value("${dramaai.async.name-server}") String nameServer,
                        @Value("${dramaai.async.topic}") String topic,
                        @Value("${dramaai.async.consumer-group}") String group,
                        @Value("${dramaai.async.max-retries}") int maxRetries,
                        @Value("${dramaai.async.retry-first-delay-level}") int firstDelayLevel) {
        if (firstDelayLevel < 1 || firstDelayLevel > 18) {
            throw new IllegalArgumentException("retry-first-delay-level must be between 1 and 18");
        }
        this.generation = generation;
        this.topic = topic;
        this.firstDelayLevel = firstDelayLevel;
        producer = new DefaultMQProducer(group + "-publisher");
        producer.setNamesrvAddr(nameServer);
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(nameServer);
        consumer.setVipChannelEnabled(false);
        // Discover a new local topic and register the consumer with its broker promptly.
        consumer.setPollNameServerInterval(2000);
        consumer.setHeartbeatBrokerInterval(2000);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setConsumeMessageBatchMaxSize(1);
        consumer.setConsumeThreadMin(2);
        consumer.setConsumeThreadMax(4);
        consumer.setMaxReconsumeTimes(maxRetries);
    }

    @PostConstruct
    void start() throws Exception {
        consumer.subscribe(topic, "*");
        consumer.registerMessageListener((MessageListenerConcurrently) this::receive);
        producer.start();
        try {
            consumer.start();
        } catch (Exception exception) {
            stop();
            throw exception;
        }
    }

    @PreDestroy
    void stop() {
        consumer.shutdown();
        producer.shutdown();
    }

    @Override
    public void publish(TaskMessage message) throws Exception {
        var payload = new Message(topic, "media-step", message.key(), message.key().getBytes(StandardCharsets.UTF_8));
        if (producer.send(payload).getSendStatus() != SendStatus.SEND_OK) {
            throw new IllegalStateException("Broker did not confirm the media step");
        }
    }

    ConsumeConcurrentlyStatus receive(List<MessageExt> messages, ConsumeConcurrentlyContext context) {
        MessageExt incoming = messages.getFirst();
        TaskMessage message;
        try {
            message = TaskMessage.parse(new String(incoming.getBody(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException exception) {
            LOG.warn("Invalid media message {}", incoming.getMsgId());
            context.setDelayLevelWhenNextConsume(-1);
            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
        }
        int attempt = incoming.getReconsumeTimes();
        AsyncGeneration.Delivery result;
        try {
            result = generation.consume(message, attempt);
        } catch (RuntimeException exception) {
            LOG.warn("Media step {} failed with {}", message.key(), exception.getClass().getSimpleName());
            try {
                result = generation.infrastructureFailure(message, attempt);
            } catch (RuntimeException unavailable) {
                LOG.warn("Media step {} state unavailable ({})", message.key(), unavailable.getClass().getSimpleName());
                result = AsyncGeneration.Delivery.RETRY;
            }
        }
        if (result == AsyncGeneration.Delivery.ACK) {
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        }
        context.setDelayLevelWhenNextConsume(result == AsyncGeneration.Delivery.DEAD_LETTER
                ? -1 : Math.min(18, firstDelayLevel + attempt));
        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
    }
}
