package com.pulseops.common.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

class JobLeasesTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JobLeases leases = new JobLeases(jdbc, "host-a/1");
    private final AtomicInteger runs = new AtomicInteger();

    @Test
    void runsWhenTheLeaseIsTakenAndKeepsItForOneAndAHalfIntervals() {
        when(jdbc.queryForList(eq(JobLeases.ACQUIRE), eq(String.class), any(), any(), any()))
                .thenReturn(List.of("host-a/1"));

        boolean ran = leases.runExclusively("alert-evaluation", Duration.ofSeconds(60), runs::incrementAndGet);

        assertThat(ran).isTrue();
        assertThat(runs).hasValue(1);
        verify(jdbc).queryForList(JobLeases.ACQUIRE, String.class, "alert-evaluation", "host-a/1", 600.0);
        verify(jdbc).update(JobLeases.FINISH, 90.0, "alert-evaluation", "host-a/1");
    }

    @Test
    void skipsWhenAnotherInstanceHoldsTheLease() {
        when(jdbc.queryForList(eq(JobLeases.ACQUIRE), eq(String.class), any(), any(), any())).thenReturn(List.of());

        assertThat(leases.runExclusively("retention", Duration.ofHours(1), runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(0);
        verify(jdbc, never()).update(eq(JobLeases.FINISH), anyDouble(), any(), any());
    }

    @Test
    void skipsWhenTheDatabaseIsUnreachable() {
        when(jdbc.queryForList(eq(JobLeases.ACQUIRE), eq(String.class), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("down"));

        assertThat(leases.runExclusively("retention", Duration.ofHours(1), runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(0);
    }

    @Test
    void finishesTheLeaseEvenWhenTheJobFails() {
        when(jdbc.queryForList(eq(JobLeases.ACQUIRE), eq(String.class), any(), any(), any()))
                .thenReturn(List.of("host-a/1"));

        assertThatThrownBy(() -> leases.runExclusively("retention", Duration.ofHours(1), () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        verify(jdbc).update(JobLeases.FINISH, 5400.0, "retention", "host-a/1");
    }

    @Test
    void runLimitIsTenIntervalsBetweenTenMinutesAndTwoHours() {
        assertThat(JobLeases.maxRun(Duration.ofSeconds(10))).isEqualTo(Duration.ofMinutes(10));
        assertThat(JobLeases.maxRun(Duration.ofMinutes(5))).isEqualTo(Duration.ofMinutes(50));
        assertThat(JobLeases.maxRun(Duration.ofHours(1))).isEqualTo(Duration.ofHours(2));
        assertThat(JobLeases.keepAfter(Duration.ofSeconds(60))).isEqualTo(Duration.ofSeconds(90));
    }
}
