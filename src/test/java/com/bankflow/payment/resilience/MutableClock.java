package com.bankflow.payment.resilience;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;

final class MutableClock extends Clock {

    private Instant currentTime;
    private final ZoneId zone;

    MutableClock(Instant currentTime) {
        this(currentTime, ZoneId.of("UTC"));
    }

    private MutableClock(Instant currentTime, ZoneId zone) {
        this.currentTime = Objects.requireNonNull(currentTime);
        this.zone = Objects.requireNonNull(zone);
    }

    void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException(
                    "duration cannot be negative"
            );
        }

        currentTime = currentTime.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(currentTime, zone);
    }

    @Override
    public Instant instant() {
        return currentTime;
    }
}
