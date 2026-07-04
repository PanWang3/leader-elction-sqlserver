package com.example.leaderelection.core;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

/**
 * Domain model representing a single row in the leader-election lease table.
 */
@Value
@Builder
public class LeaderLease {

    /** Election group name — partitions the table so multiple elections can coexist. */
    String electionGroup;

    /** Instance that currently holds (or last held) the lease. */
    String instanceId;

    /** Monotonically-increasing version used for optimistic-locking CAS. */
    long version;

    /** Absolute UTC timestamp at which this lease expires. */
    Instant expiresAt;

    /** When the lease was last acquired or refreshed. */
    Instant lastHeartbeatAt;

    // ── Derived helpers ──────────────────────────────────────────────

    /** True when {@code now} is strictly before {@link #expiresAt}. */
    public boolean isValidAt(Instant now) {
        return now.isBefore(expiresAt);
    }
}
