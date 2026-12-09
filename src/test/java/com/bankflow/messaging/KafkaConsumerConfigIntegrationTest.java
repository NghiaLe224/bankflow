
package com.bankflow.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5432/bankflow_outbox_test",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "bankflow.messaging.outbox.enabled=false"
})
class KafkaConsumerConfigIntegrationTest {

    @Autowired
    private KafkaListenerEndpointRegistry registry;

    @Autowired
    private CommonErrorHandler kafkaErrorHandler;

    @Test
    void listenerContainer_shouldUseConfiguredErrorHandler() {

        var listenerContainer = registry.getListenerContainer(
                "transfer-event-listener"
        );

        assertNotNull(listenerContainer);

        var container = assertInstanceOf(
                ConcurrentMessageListenerContainer.class,
                listenerContainer
        );

        assertInstanceOf(
                CommonContainerStoppingErrorHandler.class,
                kafkaErrorHandler
        );

        assertSame(
                kafkaErrorHandler,
                container.getCommonErrorHandler()
        );

        assertEquals(
                ContainerProperties.AckMode.RECORD,
                container.getContainerProperties().getAckMode()
        );

        assertEquals(
                "bankflow-transfer-consumer",
                container.getGroupId()
        );

        assertArrayEquals(
                new String[]{"bankflow.transfer.events"},
                container.getContainerProperties().getTopics()
        );

        assertFalse(container.isAutoStartup());

        assertFalse(container.isRunning());
    }
}
