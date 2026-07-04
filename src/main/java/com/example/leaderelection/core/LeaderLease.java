package com.example.leaderelection.core;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

/**
 * 领域模型，对应主节点选举租约表中的一行记录。
 */
@Value
@Builder
public class LeaderLease {

    /** 选举组名称 — 用于分区，使多个选举可以共存于同一张表。 */
    String electionGroup;

    /** 当前持有（或最近持有）租约的实例标识。 */
    String instanceId;

    /** 单调递增的版本号，用于乐观锁 CAS 操作。 */
    long version;

    /** 租约过期的绝对 UTC 时间戳。 */
    Instant expiresAt;

    /** 上次获取或刷新租约的时间。 */
    Instant lastHeartbeatAt;

    // ── 派生辅助方法 ──────────────────────────────────────────────────

    /** 当 {@code now} 严格早于 {@link #expiresAt} 时返回 true。 */
    public boolean isValidAt(Instant now) {
        return now.isBefore(expiresAt);
    }
}
