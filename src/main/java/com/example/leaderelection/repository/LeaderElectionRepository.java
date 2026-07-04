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
 * 主节点选举租约表的数据访问层。
 * <p>
 * 所有 CAS（比较并交换）操作均通过 UPDATE … OUTPUT … 实现为单语句原子操作，
 * 读写之间不存在时间窗口。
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

    // ── DDL 辅助（可通过代码或 schema.sql 执行）────────────────────────

    /**
     * 幂等 DDL — 如果租约表不存在则创建。
     * 每次启动时均可安全调用。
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

    // ── 核心 CAS 原语 ──────────────────────────────────────────────────

    /**
     * 通过单条 MERGE 语句以原子方式实现"不存在则插入，已过期则更新"，
     * 尝试成为主节点。
     * <p>
     * 仅当本实例胜出时（即该行现在属于我们且带有新的版本号）才返回结果行。
     * 否则返回空。
     * <p>
     * <b>原子性保证：</b>MERGE + OUTPUT 在 READ COMMITTED（及更高）
     * 隔离级别下是一条原子语句。
     *
     * @param group              选举组名称
     * @param instanceId         本实例标识
     * @param leaseDurationSeconds 租约 TTL（秒）
     * @param now                当前时刻（传入参数便于测试）
     * @return 若获得领导权则返回租约行，否则返回空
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
            // MERGE 匹配到了行但它未过期 — 其他实例是主节点。
            return Optional.empty();
        }
    }

    /**
     * 通过乐观锁刷新主节点自身租约（心跳）。
     * <p>
     * 仅当本实例仍持有该行且 {@code expectedVersion} 匹配时才会成功 —
     * 否则表示其他实例已接管。这是经典的 CAS 模式。
     *
     * @return 若心跳成功则返回更新后的租约，否则返回空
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
                    Timestamp.from(now)    // expires_at > ? — 仍然有效
            );
            return Optional.ofNullable(lease);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    /**
     * 查询当前持有有效租约的实例（即当前主节点）。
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
     * 查询本实例自身的租约行（无论是否过期，用于诊断）。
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
     * 主动让出领导权 — 删除本实例的行记录，
     * 使其他实例无需等待过期即可立即获取。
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
     * 强制指定实例成为主节点，原子性地撤销任何现有租约（无论是否过期）
     * 并为指定实例授予新租约。
     * <p>
     * 在单个事务中通过两步操作实现：
     * <ol>
     *   <li>DELETE 该选举组的所有行（撤销当前主节点）。</li>
     *   <li>INSERT 指定实例的新行。</li>
     * </ol>
     * 在 READ COMMITTED 隔离级别下配合 DELETE 上的 HOLDLOCK 提示，
     * 此操作是原子性的 — HOLDLOCK 获取范围锁，阻止并发插入。
     *
     * @return 新创建的租约
     */
    @Transactional
    public LeaderLease forceLeader(String tableName,
                                    String group,
                                    String instanceId,
                                    int leaseDurationSeconds,
                                    Instant now) {
        // 步骤 1：撤销该组的所有当前租约。
        // HOLDLOCK 确保在我们的插入之前不会有并发插入混入。
        String deleteSql = String.format("""
                DELETE FROM dbo.%s WITH (HOLDLOCK)
                 WHERE election_group = ?
                """, tableName);
        jdbc.update(deleteSql, group);

        // 步骤 2：为指定实例授予新租约。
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
     * 清理早于指定截止时间的过期租约。
     * 定期调用的清理任务（如每小时一次）。
     */
    @Transactional
    public int deleteExpiredLeases(String tableName, Instant cutoff) {
        String sql = String.format("""
                DELETE FROM dbo.%s WHERE expires_at < ?
                """, tableName);
        return jdbc.update(sql, Timestamp.from(cutoff));
    }
}
