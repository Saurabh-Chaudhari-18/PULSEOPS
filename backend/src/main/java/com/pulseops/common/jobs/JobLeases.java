package com.pulseops.common.jobs;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Makes each background job run on one backend instance at a time (ADR-032).
 *
 * <p>A job takes a lease row before it runs. The instance that ran it last keeps the lease for
 * 1.5 job intervals after finishing, so it normally runs every time and another instance takes
 * over only when it stops running the job. If an instance dies in the middle of a run, the
 * lease expires after the run's time limit. No connection is held while the job runs.
 */
@Component
public class JobLeases {

    private static final Logger log = LoggerFactory.getLogger(JobLeases.class);

    /** name, holder, seconds: take the lease if free, expired, or already ours. */
    static final String ACQUIRE = """
            INSERT INTO job_leases AS l (name, holder, acquired_at, expires_at)
            VALUES (?, ?, now(), now() + make_interval(secs => ?))
            ON CONFLICT (name) DO UPDATE
                SET holder = EXCLUDED.holder, acquired_at = EXCLUDED.acquired_at, expires_at = EXCLUDED.expires_at
                WHERE l.expires_at < now() OR l.holder = EXCLUDED.holder
            RETURNING holder
            """;

    /** seconds, name, holder: after a run, keep the lease for a while so this instance stays in charge. */
    static final String FINISH = """
            UPDATE job_leases SET expires_at = now() + make_interval(secs => ?)
            WHERE name = ? AND holder = ?
            """;

    private final JdbcTemplate jdbc;
    private final String holder;

    @Autowired
    public JobLeases(JdbcTemplate jdbc) {
        this(jdbc, instanceName());
    }

    JobLeases(JdbcTemplate jdbc, String holder) {
        this.jdbc = jdbc;
        this.holder = holder;
    }

    /** Which instance this is, as stored in the lease table. */
    public String holder() {
        return holder;
    }

    /**
     * Runs {@code work} if this instance can hold the lease for {@code job}.
     *
     * @param interval how often the job is scheduled
     * @return true when the job ran here
     */
    public boolean runExclusively(String job, Duration interval, Runnable work) {
        if (!acquire(job, maxRun(interval))) {
            log.debug("Job {} is running on another instance; skipping", job);
            return false;
        }
        try {
            work.run();
        } finally {
            try {
                jdbc.update(FINISH, seconds(keepAfter(interval)), job, holder);
            } catch (RuntimeException e) {
                log.warn("Could not update the lease of job {}: {}", job, e.toString());
            }
        }
        return true;
    }

    boolean acquire(String job, Duration lease) {
        try {
            List<String> rows = jdbc.queryForList(ACQUIRE, String.class, job, holder, seconds(lease));
            return !rows.isEmpty();
        } catch (RuntimeException e) {
            // Database unreachable: the job could not do its work anyway.
            log.warn("Could not take the lease of job {}: {}", job, e.toString());
            return false;
        }
    }

    /** Longest a run may hold the lease if its instance dies mid-run: 10 intervals, 10 min to 2 h. */
    static Duration maxRun(Duration interval) {
        Duration tenTimes = interval.multipliedBy(10);
        Duration floor = Duration.ofMinutes(10);
        Duration ceiling = Duration.ofHours(2);
        return tenTimes.compareTo(floor) < 0 ? floor : tenTimes.compareTo(ceiling) > 0 ? ceiling : tenTimes;
    }

    /** How long the lease stays with the last runner after a run: one and a half intervals. */
    static Duration keepAfter(Duration interval) {
        return interval.plus(interval.dividedBy(2));
    }

    private static double seconds(Duration d) {
        return d.toMillis() / 1000.0;
    }

    private static String instanceName() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown-host";
        }
        if (host.length() > 120) {
            host = host.substring(0, 120);
        }
        return host + "/" + UUID.randomUUID();
    }
}
