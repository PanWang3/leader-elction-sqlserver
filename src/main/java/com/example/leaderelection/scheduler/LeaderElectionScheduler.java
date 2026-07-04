package com.example.leaderelection.scheduler;

import com.example.leaderelection.config.LeaderElectionProperties;
import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.repository.LeaderElectionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

/**
 * Scheduler that drives the election cycle and periodic housekeeping.
 * <p>
 * Three independent schedules:
 * <ol>
 *   <li><b>Heartbeat tick</b> — fires at {@code heartbeatIntervalSeconds}.
 *       Only the leader acts; followers skip.</li>
 *   <li><b>Election tick</b> — fires at {@code electionIntervalSeconds}.
 *       Only followers act; the leader skips.</li>
 *   <li><b>Housekeeping</b> — low-frequency cleanup of long-expired rows.</li>
 * </ol>
 * <p>
 * This split lets the leader heartbeat aggressively (e.g. every 5 s) while
 * followers poll lazily (e.g. every 15 s) to reduce database load.
 */
@Slf4j
@Component
public class LeaderElectionScheduler {

    private final LeaderElectionService service;
    private final LeaderElectionRepository repo;
    private final LeaderElectionProperties props;

    public LeaderElectionScheduler(LeaderElectionService service,
                                    LeaderElectionRepository repo,
                                    LeaderElectionProperties props) {
        this.service = service;
        this.repo = repo;
        this.props = props;
    }

    /**
     * Heartbeat — leader-only tick. Refreshes the lease to prevent expiry.
     */
    @Scheduled(fixedRateString = "#{leaderElectionProperties.heartbeatIntervalSeconds * 1000L}")
    public void heartbeatTick() {
        try {
            service.heartbeat();
        } catch (Exception e) {
            log.error("Unhandled error in heartbeat tick", e);
        }
    }

    /**
     * Election — follower-only tick. Attempts to acquire the lease.
     */
    @Scheduled(fixedRateString = "#{leaderElectionProperties.electionIntervalSeconds * 1000L}")
    public void electionTick() {
        try {
            service.tryElect();
        } catch (Exception e) {
            log.error("Unhandled error in election tick", e);
        }
    }

    /**
     * Housekeeping — prunes lease rows that expired more than 2× the
     * lease duration ago (generous window to avoid pruning rows useful
     * for diagnostics).
     */
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    public void housekeeping() {
        try {
            Instant cutoff = Instant.now()
                    .minus(props.getLeaseDurationSeconds() * 2L, ChronoUnit.SECONDS);
            int deleted = repo.deleteExpiredLeases(props.getTableName(), cutoff);
            if (deleted > 0) {
                log.info("Housekeeping: deleted {} expired lease rows", deleted);
            }
        } catch (Exception e) {
            log.error("Unhandled error during housekeeping", e);
        }
    }
}
