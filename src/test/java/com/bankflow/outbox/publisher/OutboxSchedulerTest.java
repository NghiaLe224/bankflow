
package com.bankflow.outbox.publisher;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OutboxSchedulerTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(OutboxScheduler.class)
                    .withBean(
                            OutboxPublisher.class,
                            () -> mock(OutboxPublisher.class)
                    )
                    .withPropertyValues(
                            "bankflow.messaging.outbox.fixed-delay-ms=5000"
                    );

    @Test
    void shouldRegisterSchedulerAndDelegateWhenEnabled() {

        contextRunner
                .withPropertyValues(
                        "bankflow.messaging.outbox.enabled=true",
                        "bankflow.messaging.outbox.batch-size=37"
                )
                .run(context -> {

                    assertThat(context)
                            .hasSingleBean(OutboxScheduler.class);

                    OutboxScheduler scheduler =
                            context.getBean(OutboxScheduler.class);

                    OutboxPublisher publisher =
                            context.getBean(OutboxPublisher.class);

                    scheduler.publishPendingEvents();

                    verify(publisher)
                            .publishPendingEvents(37);

                    verifyNoMoreInteractions(publisher);
                });
    }

    @Test
    void shouldNotRegisterSchedulerWhenDisabled() {

        contextRunner
                .withPropertyValues(
                        "bankflow.messaging.outbox.enabled=false",
                        "bankflow.messaging.outbox.batch-size=100"
                )
                .run(context -> {

                    assertThat(context)
                            .doesNotHaveBean(OutboxScheduler.class);

                    assertThat(context)
                            .hasSingleBean(OutboxPublisher.class);

                    verifyNoInteractions(
                            context.getBean(OutboxPublisher.class)
                    );
                });
    }

    @Test
    void shouldNotRegisterSchedulerWhenEnabledPropertyIsMissing() {

        contextRunner
                .withPropertyValues(
                        "bankflow.messaging.outbox.batch-size=100"
                )
                .run(context -> {

                    assertThat(context)
                            .doesNotHaveBean(OutboxScheduler.class);

                    assertThat(context)
                            .hasSingleBean(OutboxPublisher.class);

                    verifyNoInteractions(
                            context.getBean(OutboxPublisher.class)
                    );
                });
    }

    @Test
    void shouldFailContextStartupWhenBatchSizeIsInvalid() {

        contextRunner
                .withPropertyValues(
                        "bankflow.messaging.outbox.enabled=true",
                        "bankflow.messaging.outbox.batch-size=0"
                )
                .run(context -> {

                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class
                            )
                            .hasRootCauseMessage(
                                    "Batch size must be greater than zero"
                            );
                });
    }
}
