package com.example.leaderelection.repository;

import com.example.leaderelection.core.LeaderLease;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/**
 * Data-access layer for the leader-election lease table.
 * <p>
 * All CAS (compare-and-swap) operations are single-statement atomic via
 * UPDATE … OUTPUT … so there is zero window between read and write.
 */
@Repository
public class LeaderElectionRepository {

    private static final RowMapper<LeaderLease> ROW_MAPPER = (rs, _rowNum) -> LeaderLease.builder()
            .electionGroup(rs.getString("election_group"))
            .instanceId(rs.getString("instance_id"))
            .version(rs.getLong("version"))
            .expiresAt(rs.getTimestamp("expires_at").toInstant())
            .lastHeartbeatAt(rs.getTimestamp("last_heartbeat_at").toInstant())
            .build();

    private final JdbcTemplate jdbc;

    public LeaderElectionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── DDL helpers (run programmatically or via schema.sql) ─────────

    /**
     * Idempotent DDL — creates the lease table if it does not exist.
     * Safe to call on every startup.
     */
    @Transactional
    public void ensureTableExists(String tableName) {
        String sql = String.format("""
                IF OBJECT_ID(N'dbo.%s', N'U') IS NULL
                BEGIN
                    CREATE TABLE dbo.%s (
                        election_group    NVARCHAR(128)   NOT NULL,
                        instance_id       NVARCHAR(256)   NOT NULL,
                        version           BIGINT          NOT NULL DEFAULT 0,
                        expires_at        DATETIME2(3)    NOT NULL,
                        last_heartbeat_at DATETIME2(3)    NOT NULL,
                        created_at        DATETIME2(3)    NOT NULL DEFAULT SYSUTCDATETIME(),
                        CONSTRAINT pk_%s PRIMARY KEY CLUSTERED (election_group, instance_id)
                    );
                    CREATE NONCLUSTERED INDEX ix_%s_leader
                        ON dbo.%s (election_group, expires_at, version DESC);
                END
                """, tableName, tableName, tableName, tableName, tableName);
        jdbc.execute(sql);
    }

    // ── Core CAS primitives ──────────────────────────────────────────

    /**
     * Try to become leader via an atomic INSERT-if-not-exists-or-UPDATE-if-expired
     * using a single MERGE statement.
     * <p>
     * Returns the resulting row ONLY when this instance won (i.e. the row
     * now belongs to us with our new version). Returns empty otherwise.
     * <p>
     * <b>Atomicity guarantee:</b> MERGE + OUTPUT is a single atomic
     * statement under READ COMMITTED (and higher) isolation levels.
     *
     * @param group      election group name
     * @param instanceId our instance id
     * @param leaseDurationSeconds lease TTL in seconds
     * @param now        current instant (passed in for testability)
     * @return the lease row if we acquired leadership, empty otherwise
     */
    @Transactional
    public Optional<LeaderLease> tryAcquireLease(String tableName,
                                                  String group,
                                                  String instanceId,
                                                  int leaseDurationSeconds,
                                                  Instant now) {
        Instant expiresAt = now.plusSeconds(leaseDurationSeconds);

        String sql = String.format("""
                MERGE INTO dbo.%s WITH (HOLDLOCK) AS target
                USING (SELECT ? AS election_group, ? AS instance_id) AS source
                   ON target.election_group = source.election_group
                  AND target.instance_id   = source.instance_id
                WHEN MATCHED AND target.expires_at < ?
                    THEN UPDATE SET
                            instance_id       = source.instance_id,
                            version           = target.version + 1,
                            expires_at        = ?,
                            last_heartbeat_at = ?
                WHEN NOT MATCHED THEN
                    INSERT (election_group, instance_id, version, expires_at, last_heartbeat_at)
                    VALUES (source.election_group, source.instance_id, 1, ?, ?)
                OUTPUT INSERTED.election_group,
                       INSERTED.instance_id,
                       INSERTED.version,
                       INSERTED.expires_at,
                       INSERTED.last_heartbeat_at;
                """, tableName);

        try {
            LeaderLease lease = jdbc.queryForObject(sql, ROW_MAPPER,
                    group, instanceId,
                    Timestamp.from(now),           // MATCHED AND expires_at < ?
                    Timestamp.from(expiresAt),     // THEN UPDATE SET expires_at
                    Timestamp.from(now),           // THEN UPDATE SET last_heartbeat_at
                    Timestamp.from(expiresAt),     // INSERT expires_at
                    Timestamp.from(now)            // INSERT last_heartbeat_at
            );
            return Optional.ofNullable(lease);
        } catch (EmptyResultDataAccessException e) {
            // MERGE matched the row but it was NOT expired — someone else is leader.
            return Optional.empty();
        }
    }

    /**
     * Refresh the leader's own lease (heartbeat) via optimistic locking.
     * <p>
     * Only succeeds when our instance still holds the row AND our
     * {@code expectedVersion} matches — otherwise some other instance has
     * taken over. This is the canonical CAS pattern.
     *
     * @return the updated lease if the heartbeat succeeded, empty otherwise
     */
    @Transactional
    public Optional<LeaderLease> refreshLease(String tableName,
                                               String group,
                                               String instanceId,
                                               long expectedVersion,
                                               int leaseDurationSeconds,
                                               Instant now) {
        Instant expiresAt = now.plusSeconds(leaseDurationSeconds);

        String sql = String.format("""
                UPDATE dbo.%s
                   SET version           = version + 1,
                       expires_at        = ?,
                       last_heartbeat_at = ?
                 OUTPUT INSERTED.election_group,
                        INSERTED.instance_id,
                        INSERTED.version,
                        INSERTED.expires_at,
                        INSERTED.last_heartbeat_at
                 WHERE election_group = ?
                   AND instance_id    = ?
                   AND version        = ?
                   AND expires_at     > ?
                """, tableName);

        try {
            LeaderLease lease = jdbc.queryForObject(sql, ROW_MAPPER,
                    Timestamp.from(expiresAt),
                    Timestamp.from(now),
                    group,
                    instanceId,
                    expectedVersion,
                    Timestamp.from(now)    // expires_at > ? — still valid
            );
            return Optional.ofNullable(lease);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    /**
     * Read whoever currently holds a valid lease (the current leader).
     */
    public Optional<LeaderLease> findCurrentLeader(String tableName,
                                                    String group,
                                                    Instant now) {
        String sql = String.format("""
                SELECT TOP 1 election_group, instance_id, version, expires_at, last_heartbeat_at
                  FROM dbo.%s
                 WHERE election_group = ?
                   AND expires_at     > ?
                 ORDER BY version DESC
                """, tableName);

        try {
            LeaderLease lease = jdbc.queryForObject(sql, ROW_MAPPER,
                    group, Timestamp.from(now));
            return Optional.ofNullable(lease);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    /**
     * Read our own lease row regardless of expiry (useful for diagnostics).
     */
    public Optional<LeaderLease> findOwnLease(String tableName,
                                               String group,
                                               String instanceId) {
        String sql = String.format("""
                SELECT election_group, instance_id, version, expires_at, last_heartbeat_at
                  FROM dbo.%s
                 WHERE election_group = ?
                   AND instance_id    = ?
                """, tableName);

        try {
            LeaderLease lease = jdbc.queryForObject(sql, ROW_MAPPER, group, instanceId);
            return Optional.ofNullable(lease);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    /**
     * Voluntarily yield leadership — delete our row so another instance
     * can immediately acquire without waiting for expiry.
     */
    @Transactional
    public boolean yieldLeadership(String tableName, String group, String instanceId) {
        String sql = String.format("""
                DELETE FROM dbo.%s
                 WHERE election_group = ?
                   AND instance_id    = ?
                """, tableName);
        return jdbc.update(sql, group, instanceId) > 0;
    }

    /**
     * Force a specific instance to become leader by atomically revoking
     * any existing lease (expired or not) and granting a fresh one to the
     * designated instance.
     * <p>
     * Implemented as a two-step operation within a single transaction:
     * <ol>
     *   <li>DELETE all rows for this election group (revoke current leader).</li>
     *   <li>INSERT a new row for the designated instance.</li>
     * </ol>
     * This is atomic under READ COMMITTED isolation with the HOLDLOCK hint
     * on the delete, which acquires a range lock preventing concurrent inserts.
     *
     * @return the newly created lease
     */
    @Transactional
    public LeaderLease forceLeader(String tableName,
                                    String group,
                                    String instanceId,
                                    int leaseDurationSeconds,
                                    Instant now) {
        // Step 1: Revoke ALL current leases for this group.
        // HOLDLOCK ensures no concurrent insert can slip in before our insert.
        String deleteSql = String.format("""
                DELETE FROM dbo.%s WITH (HOLDLOCK)
                 WHERE election_group = ?
                """, tableName);
        jdbc.update(deleteSql, group);

        // Step 2: Grant a fresh lease to the designated instance.
        Instant expiresAt = now.plusSeconds(leaseDurationSeconds);
        String insertSql = String.format("""
                INSERT INTO dbo.%s (election_group, instance_id, version, expires_at, last_heartbeat_at)
                OUTPUT INSERTED.election_group,
                       INSERTED.instance_id,
                       INSERTED.version,
                       INSERTED.expires_at,
                       INSERTED.last_heartbeat_at
                VALUES (?, ?, 1, ?, ?)
                """, tableName);

        return jdbc.queryForObject(insertSql, ROW_MAPPER,
                group, instanceId,
                Timestamp.from(expiresAt),
                Timestamp.from(now));
    }

    /**
     * Clean up expired leases older than the given cutoff.
     * Housekeeping — call periodically (e.g. once an hour).
     */
    @Transactional
    public int deleteExpiredLeases(String tableName, Instant cutoff) {
        String sql = String.format("""
                DELETE FROM dbo.%s WHERE expires_at < ?
                """, tableName);
        return jdbc.update(sql, Timestamp.from(cutoff));
    }
}
