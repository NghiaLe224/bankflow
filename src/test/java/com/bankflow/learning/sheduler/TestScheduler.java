package com.bankflow.learning.sheduler;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class TestScheduler {
    public static void main(String[] args) throws InterruptedException {

        ScheduledExecutorService scheduler =
                Executors.newSingleThreadScheduledExecutor();

        scheduler.scheduleWithFixedDelay(
                () -> System.out.println("Checking payments..."),
                0,
                5,
                TimeUnit.SECONDS
        );

        Thread.sleep(16_000);

        scheduler.shutdown();
        scheduler.awaitTermination(5, TimeUnit.SECONDS);
    }
}
