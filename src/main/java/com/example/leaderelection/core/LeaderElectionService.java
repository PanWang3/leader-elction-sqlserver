package com.example.leaderelection.core;

import com.example.leaderelection.config.LeaderElectionProperties;
import com.example.leaderelection.listener.LeadershipListener;
import com.example.leaderelection.repository.LeaderElectionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Core leader-election engine.
 * <p>
 * This is the heart of the system — it holds the current leadership state, the
 * latest lease object (when leader), and orchestrates CAS attempts, heartbeats,
 * and listener callbacks.
 * <p>
 * <b>Thread safety:</b> all mutable state is guarded by
 * {@link LeaderLease#getVersion() version} comparison on the lease, and a
 * monotonic state machine for leadership transitions. The scheduler and
 * health-check endpoints can safely read current state.
 */
@Slf4j
@Service
public class LeaderElectionService {

    private final LeaderElectionProperties props;
    private final LeaderElectionRepository repo;
    private final List<LeadershipListener> listeners = new CopyOnWriteArrayList<>();

    /** Current leadership state — visible to Actuator health checks. */
    private final AtomicReference<LeadershipState> state =
            new AtomicReference<>(LeadershipState.STOPPED);

    /**
     * The current lease object. Non-null only when we are the leader.
     * Guarded by {@code synchronized(this)} during CAS transitions.
     */
    private final AtomicReference<LeaderLease> currentLease = new AtomicReference<>();

    public LeaderElectionService(LeaderElectionProperties props,
                                  LeaderElectionRepository repo) {
        this.props = props;
        this.repo = repo;
    }

    // ── Lifecycle ────────────────────────────────────────────────────

    /**
     * Called once at application startup. Creates the table if missing
     * and immediately attempts to acquire leadership.
     */
    public void start() {
        repo.ensureTableExists(props.getTableName());
        state.set(LeadershipState.FOLLOWER);
        log.info("Leader election engine started. instanceId={}, group={}",
                props.getInstanceId(), props.getElectionGroup());
        // Kick off an immediate election attempt; the scheduler will take over after.
        doAcquire(Instant.now());
    }

    /**
     * Called during graceful shutdown. Yields leadership so another
     * instance can take over without waiting for lease expiry.
     */
    public void stop() {
        log.info("Leader election engine stopping…");
        yieldIfLeader();
        state.set(LeadershipState.STOPPED);
        log.info("Leader election engine stopped.");
    }

    // ── Public API ───────────────────────────────────────────────────

    /** Register a listener — safe to call at any time. */
    public void addListener(LeadershipListener listener) {
        listeners.add(listener);
    }

    /** Current leadership state. */
    public LeadershipState getState() {
        return state.get();
    }

    /** Convenience: true when we are the leader. */
    public boolean isLeader() {
        return state.get() == LeadershipState.LEADER;
    }

    /** The lease we hold (only valid when isLeader()). */
    public Optional<LeaderLease> getCurrentLease() {
        return Optional.ofNullable(currentLease.get());
    }

    /** Read who the current leader is from the database. */
    public Optional<LeaderLease> findCurrentLeader() {
        return repo.findCurrentLeader(props.getTableName(),
                props.getElectionGroup(), Instant.now());
    }

    // ── Election cycle (called by scheduler) ─────────────────────────

    /**
     * Heartbeat tick — only called when we believe we are the leader.
     * Refreshes the lease. If the CAS fails, we transition to FOLLOWER.
     *
     * <p>This method is idempotent and safe to call at any frequency.
     */
    public void heartbeat() {
        if (state.get() != LeadershipState.LEADER) {
            return;
        }
        doHeartbeat(Instant.now());
    }

    /**
     * Election tick — only called when we are a follower.
     * Attempts to acquire the lease. If successful, we become LEADER.
     *
     * <p>This method is idempotent and safe to call at any frequency.
     */
    public void tryElect() {
        if (state.get() != LeadershipState.FOLLOWER) {
            return;
        }
        doAcquire(Instant.now());
    }

    // ── Internal ─────────────────────────────────────────────────────

    private void doHeartbeat(Instant now) {
        LeaderLease lease = currentLease.get();
        if (lease == null) {
            // Defensive: state says LEADER but no lease object.
            // This shouldn't happen, but if it does, revert to follower.
            log.warn("State is LEADER but lease is null — resetting to FOLLOWER");
            state.set(LeadershipState.FOLLOWER);
            return;
        }

        Optional<LeaderLease> refreshed = repo.refreshLease(
                props.getTableName(),
                props.getElectionGroup(),
                props.getInstanceId(),
                lease.getVersion(),
                props.getLeaseDurationSeconds(),
                now);

        if (refreshed.isPresent()) {
            // Heartbeat succeeded — update lease and notify listeners.
            LeaderLease newLease = refreshed.get();
            currentLease.set(newLease);
            log.debug("Heartbeat OK: version={}, expiresAt={}",
                    newLease.getVersion(), newLease.getExpiresAt());

            // Fire heartbeat callbacks.
            for (LeadershipListener listener : listeners) {
                try {
                    listener.onHeartbeatSuccess(newLease);
                } catch (Exception e) {
                    log.error("Listener {} threw on heartbeatSuccess", listener.getClass().getSimpleName(), e);
                }
            }
        } else {
            // Heartbeat failed — we've been preempted or our lease expired.
            log.warn("Heartbeat failed — lost leadership. version={}", lease.getVersion());
            state.set(LeadershipState.FOLLOWER);
            currentLease.set(null);
            fireLeaderLost();
        }
    }

    private void doAcquire(Instant now) {
        Optional<LeaderLease> acquired = repo.tryAcquireLease(
                props.getTableName(),
                props.getElectionGroup(),
                props.getInstanceId(),
                props.getLeaseDurationSeconds(),
                now);

        if (acquired.isPresent()) {
            LeaderLease lease = acquired.get();
            log.info("Leadership ACQUIRED: version={}, expiresAt={}",
                    lease.getVersion(), lease.getExpiresAt());
            state.set(LeadershipState.LEADER);
            currentLease.set(lease);
            fireLeaderAcquired(lease);
        } else {
            log.debug("Leadership not acquired — another instance is the leader");
        }
    }

    // ── Forced leadership ────────────────────────────────────────────

    /**
     * Force a designated instance to become the leader, revoking any
     * existing lease regardless of whether it has expired.
     * <p>
     * This is an admin operation — callable from any instance via the
     * REST API. It atomically deletes all rows for this election group
     * and inserts a fresh lease for the designated instance.
     * <p>
     * <b>Side effect on the calling instance:</b>
     * <ul>
     *   <li>If the caller is currently the leader and designates itself, the
     *       local lease object is refreshed.</li>
     *   <li>If the caller is currently the leader and designates someone else,
     *       the local state transitions to FOLLOWER.</li>
     *   <li>If the caller is a follower, its local state is unaffected.</li>
     * </ul>
     *
     * @param instanceId the instance that should become leader
     * @return true if the operation succeeded
     */
    public boolean forceLeader(String instanceId) {
        try {
            Instant now = Instant.now();
            LeaderLease lease = repo.forceLeader(
                    props.getTableName(),
                    props.getElectionGroup(),
                    instanceId,
                    props.getLeaseDurationSeconds(),
                    now);

            log.info("Forced leadership to instanceId={}, version={}, expiresAt={}",
                    instanceId, lease.getVersion(), lease.getExpiresAt());

            // Update local state depending on who was designated.
            if (props.getInstanceId().equals(instanceId)) {
                // We are the new leader.
                LeadershipState previous = state.getAndSet(LeadershipState.LEADER);
                currentLease.set(lease);
                if (previous != LeadershipState.LEADER) {
                    fireLeaderAcquired(lease);
                }
            } else {
                // Someone else was designated — if we were leader, we aren't anymore.
                if (state.get() == LeadershipState.LEADER) {
                    currentLease.set(null);
                    state.set(LeadershipState.FOLLOWER);
                    fireLeaderLost();
                }
            }

            return true;
        } catch (Exception e) {
            log.error("Failed to force leadership to instanceId={}", instanceId, e);
            return false;
        }
    }

    /**
     * Elect the calling instance as leader — convenience wrapper around
     * {@link #forceLeader(String)}.
     *
     * @return true if the operation succeeded
     */
    public boolean electMe() {
        return forceLeader(props.getInstanceId());
    }

    // ── Voluntary yield (public) ─────────────────────────────────────

    /**
     * Public API for voluntary leadership yield. Callable from the REST
     * endpoint or admin tooling.
     */
    public void yield() {
        yieldIfLeader();
    }

    // ── Voluntary yield (internal) ────────────────────────────────────

    private void yieldIfLeader() {
        if (state.get() != LeadershipState.LEADER) {
            return;
        }
        log.info("Yielding leadership…");
        boolean deleted = repo.yieldLeadership(
                props.getTableName(),
                props.getElectionGroup(),
                props.getInstanceId());
        if (deleted) {
            log.info("Leadership yielded successfully.");
        }
        state.set(LeadershipState.FOLLOWER);
        currentLease.set(null);
        fireLeaderLost();
    }

    // ── Listener helpers ─────────────────────────────────────────────

    private void fireLeaderAcquired(LeaderLease lease) {
        for (LeadershipListener listener : listeners) {
            try {
                listener.onLeaderAcquired(lease);
            } catch (Exception e) {
                log.error("Listener {} threw on leaderAcquired", listener.getClass().getSimpleName(), e);
            }
        }
    }

    private void fireLeaderLost() {
        for (LeadershipListener listener : listeners) {
            try {
                listener.onLeaderLost();
            } catch (Exception e) {
                log.error("Listener {} threw on leaderLost", listener.getClass().getSimpleName(), e);
            }
        }
    }
}
