package com.candor.task;

import java.time.Duration;
import java.util.Random;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RetryBackoffTest {

    private final RetryBackoff backoff = new RetryBackoff(Duration.ofSeconds(5), Duration.ofMinutes(5), new Random());

    @RepeatedTest(20)
    void growsExponentiallyWithJitterBetweenHalfAndFull() {
        assertThat(backoff.delayAfter(1, null)).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(5));
        assertThat(backoff.delayAfter(2, null)).isBetween(Duration.ofSeconds(5), Duration.ofSeconds(10));
        assertThat(backoff.delayAfter(4, null)).isBetween(Duration.ofSeconds(20), Duration.ofSeconds(40));
    }

    @Test
    void neverExceedsTheCeiling() {
        assertThat(backoff.delayAfter(30, null)).isLessThanOrEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void honoursALongerServerHintButCapsIt() {
        assertThat(backoff.delayAfter(1, Duration.ofSeconds(30))).isEqualTo(Duration.ofSeconds(30));
        assertThat(backoff.delayAfter(1, Duration.ofHours(2))).isEqualTo(Duration.ofMinutes(10));
    }
}
