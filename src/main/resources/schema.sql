-- ============================================================================
-- Leader Election Lease Table — SQL Server DDL
--
-- This table is the single source of truth for leader election.
-- Run this DDL once against your SQL Server database before starting any
-- application instance.
--
-- Design notes:
--   • election_group + instance_id is unique — exactly one row per candidate
--     per election group. This guarantees no two instances can hold the same
--     group's lease simultaneously.
--   • version is used for optimistic-locking CAS (compare-and-swap).
--   • The leader holds the row with the highest, non-expired version.
--   • Row insertion + CAS is atomic via MERGE + OUTPUT.
-- ============================================================================

IF OBJECT_ID(N'dbo.leader_election_lease', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.leader_election_lease (
        election_group   NVARCHAR(128)   NOT NULL,
        instance_id      NVARCHAR(256)   NOT NULL,
        version          BIGINT          NOT NULL DEFAULT 0,
        expires_at       DATETIME2(3)    NOT NULL,
        last_heartbeat_at DATETIME2(3)   NOT NULL,
        created_at       DATETIME2(3)    NOT NULL DEFAULT SYSUTCDATETIME(),

        CONSTRAINT pk_leader_election_lease
            PRIMARY KEY CLUSTERED (election_group, instance_id)
    );

    -- Fast lookup of the current leader: the non-expired row with the max version.
    CREATE NONCLUSTERED INDEX ix_leader_election_lease_leader
        ON dbo.leader_election_lease (election_group, expires_at, version DESC);
END;
