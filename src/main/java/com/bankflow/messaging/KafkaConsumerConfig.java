package com.bankflow.messaging;

import com.bankflow.common.exception.InvalidEventException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.Objects;

@Configuration
public class KafkaConsumerConfig {

    @Bean
    public CommonErrorHandler kafkaErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,

            @Value("${bankflow.messaging.transfer-topic}")
            String transferTopic,

            @Value("${bankflow.messaging.transfer-dlt-topic}")
            String deadLetterTopic,

            @Value("${bankflow.messaging.consumer.retry-delay-ms}")
            long retryDelayMs,

            @Value("${bankflow.messaging.consumer.max-retries}")
            long maxRetries
    ) {
        Objects.requireNonNull(
                kafkaTemplate,
                "KafkaTemplate must not be null"
        );

        if (transferTopic == null || transferTopic.isBlank()) {
            throw new IllegalArgumentException(
                    "Transfer topic must not be blank"
            );
        }

        if (deadLetterTopic == null || deadLetterTopic.isBlank()) {
            throw new IllegalArgumentException(
                    "Dead letter topic must not be blank"
            );
        }

        if (transferTopic.equals(deadLetterTopic)) {
            throw new IllegalArgumentException(
                    "Dead letter topic must differ from transfer topic"
            );
        }

        if (retryDelayMs < 0) {
            throw new IllegalArgumentException(
                    "Retry delay must not be negative"
            );
        }

        if (maxRetries < 0) {
            throw new IllegalArgumentException(
                    "Max retries must not be negative"
            );
        }

        DeadLetterPublishingRecoverer recoverer =
                new DeadLetterPublishingRecoverer(
                        kafkaTemplate,
                        (record, exception) ->
                                new TopicPartition(
                                        deadLetterTopic,
                                        record.partition()
                                )
                );

        recoverer.setFailIfSendResultIsError(true);

        FixedBackOff backOff = new FixedBackOff(
                retryDelayMs,
                maxRetries
        );

        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler(
                        recoverer,
                        backOff
                );

        errorHandler.addNotRetryableExceptions(
                InvalidEventException.class
        );

        errorHandler.setAckAfterHandle(true);

        return errorHandler;
    }
}