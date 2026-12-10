package com.bankflow.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    @Bean
    public NewTopic transferEventsTopic(
            @Value("${bankflow.messaging.transfer-topic}")
            String topic,
            @Value("${bankflow.messaging.partitions}")
            int partitions,
            @Value("${bankflow.messaging.replication-factor}")
            int replicationFactor,
            @Value("${bankflow.messaging.min-insync-replicas}")
            int minInsyncReplicas
    ) {
        return TopicBuilder
                .name(topic)
                .partitions(partitions)
                .replicas(replicationFactor)
                .config(
                        TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG,
                        String.valueOf(minInsyncReplicas)
                )
                .build();
    }

    @Bean
    public NewTopic transferEventsDltTopic(
            @Value("${bankflow.messaging.transfer-dlt-topic}")
            String topic,

            @Value("${bankflow.messaging.partitions}")
            int partitions,

            @Value("${bankflow.messaging.replication-factor}")
            int replicationFactor,

            @Value("${bankflow.messaging.min-insync-replicas}")
            int minInsyncReplicas
    ) {
        return TopicBuilder
                .name(topic)
                .partitions(partitions)
                .replicas(replicationFactor)
                .config(
                        TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG,
                        String.valueOf(minInsyncReplicas)
                )
                .build();
    }
}
