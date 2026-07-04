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
 * 核心主节点选举引擎。
 * <p>
 * 这是整个系统的核心 — 它持有当前的领导权状态、最新的租约对象（当为主节点时），
 * 并协调 CAS 尝试、心跳和监听器回调。
 * <p>
 * <b>线程安全：</b>所有可变状态通过租约的 {@link LeaderLease#getVersion() 版本号}
 * 比较以及领导权转换的单调状态机来保证安全。
 * 调度器和健康检查端点可以安全地读取当前状态。
 */
@Slf4j
@Service
public class LeaderElectionService {

    private final LeaderElectionProperties props;
    private final LeaderElectionRepository repo;
    private final List<LeadershipListener> listeners = new CopyOnWriteArrayList<>();

    /** 当前的领导权状态 — 对 Actuator 健康检查可见。 */
    private final AtomicReference<LeadershipState> state =
            new AtomicReference<>(LeadershipState.STOPPED);

    /**
     * 当前的租约对象。仅当我们是主节点时非空。
     * 在 CAS 转换期间由 {@code synchronized(this)} 保护。
     */
    private final AtomicReference<LeaderLease> currentLease = new AtomicReference<>();

    public LeaderElectionService(LeaderElectionProperties props,
                                  LeaderElectionRepository repo) {
        this.props = props;
        this.repo = repo;
    }

    // ── 生命周期 ──────────────────────────────────────────────────────

    /**
     * 在应用启动时调用一次。如果表不存在则创建，
     * 并立即尝试获取领导权。
     */
    public void start() {
        repo.ensureTableExists(props.getTableName());
        state.set(LeadershipState.FOLLOWER);
        log.info("Leader election engine started. instanceId={}, group={}",
                props.getInstanceId(), props.getElectionGroup());
        // 立即发起一次选举尝试；之后由调度器接管。
        doAcquire(Instant.now());
    }

    /**
     * 在优雅关闭时调用。主动让出领导权，以便其他实例
     * 无需等待租约过期即可接管。
     */
    public void stop() {
        log.info("Leader election engine stopping…");
        yieldIfLeader();
        state.set(LeadershipState.STOPPED);
        log.info("Leader election engine stopped.");
    }

    // ── 公共 API ───────────────────────────────────────────────────────

    /** 注册监听器 — 可在任意时刻安全调用。 */
    public void addListener(LeadershipListener listener) {
        listeners.add(listener);
    }

    /** 当前的领导权状态。 */
    public LeadershipState getState() {
        return state.get();
    }

    /** 便捷方法：当为主节点时返回 true。 */
    public boolean isLeader() {
        return state.get() == LeadershipState.LEADER;
    }

    /** 当前持有的租约（仅在 isLeader() 为 true 时有效）。 */
    public Optional<LeaderLease> getCurrentLease() {
        return Optional.ofNullable(currentLease.get());
    }

    /** 从数据库中查询当前的主节点是谁。 */
    public Optional<LeaderLease> findCurrentLeader() {
        return repo.findCurrentLeader(props.getTableName(),
                props.getElectionGroup(), Instant.now());
    }

    // ── 选举周期（由调度器调用）────────────────────────────────────────

    /**
     * 心跳周期 — 仅当我们认为自己是主节点时调用。
     * 刷新租约。如果 CAS 失败，则转换为 FOLLOWER 状态。
     *
     * <p>此方法是幂等的，可以任意频率安全调用。
     */
    public void heartbeat() {
        if (state.get() != LeadershipState.LEADER) {
            return;
        }
        doHeartbeat(Instant.now());
    }

    /**
     * 选举周期 — 仅当我们是从节点时调用。
     * 尝试获取租约。如果成功，则成为 LEADER。
     *
     * <p>此方法是幂等的，可以任意频率安全调用。
     */
    public void tryElect() {
        if (state.get() != LeadershipState.FOLLOWER) {
            return;
        }
        doAcquire(Instant.now());
    }

    // ── 内部实现 ───────────────────────────────────────────────────────

    private void doHeartbeat(Instant now) {
        LeaderLease lease = currentLease.get();
        if (lease == null) {
            // 防御：状态为 LEADER 但没有租约对象。
            // 这在正常情况下不应发生，但如果发生了，则回退为从节点。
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
            // 心跳成功 — 更新租约并通知监听器。
            LeaderLease newLease = refreshed.get();
            currentLease.set(newLease);
            log.debug("Heartbeat OK: version={}, expiresAt={}",
                    newLease.getVersion(), newLease.getExpiresAt());

            // 触发心跳回调。
            for (LeadershipListener listener : listeners) {
                try {
                    listener.onHeartbeatSuccess(newLease);
                } catch (Exception e) {
                    log.error("Listener {} threw on heartbeatSuccess", listener.getClass().getSimpleName(), e);
                }
            }
        } else {
            // 心跳失败 — 我们被抢占或租约已过期。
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

    // ── 强制领导权 ────────────────────────────────────────────────────

    /**
     * 强制指定实例成为主节点，撤销任何现有租约（无论是否已过期）。
     * <p>
     * 这是一个管理操作 — 可通过 REST API 从任意实例调用。
     * 它原子性地删除该选举组的所有行，并为指定实例插入一条新租约。
     * <p>
     * <b>对调用方实例的副作用：</b>
     * <ul>
     *   <li>如果调用方当前是主节点且指定自己，则本地租约对象会被刷新。</li>
     *   <li>如果调用方当前是主节点但指定了其他实例，则本地状态转换为 FOLLOWER。</li>
     *   <li>如果调用方是从节点，其本地状态不受影响。</li>
     * </ul>
     *
     * @param instanceId 应成为主节点的实例标识
     * @return 操作是否成功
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

            // 根据被指定的实例更新本地状态。
            if (props.getInstanceId().equals(instanceId)) {
                // 我们是新的主节点。
                LeadershipState previous = state.getAndSet(LeadershipState.LEADER);
                currentLease.set(lease);
                if (previous != LeadershipState.LEADER) {
                    fireLeaderAcquired(lease);
                }
            } else {
                // 其他实例被指定 — 如果我们之前是主节点，现在不再是了。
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
     * 将调用方实例推举为主节点 — {@link #forceLeader(String)} 的便捷包装。
     *
     * @return 操作是否成功
     */
    public boolean electMe() {
        return forceLeader(props.getInstanceId());
    }

    // ── 主动让出（公共） ───────────────────────────────────────────────

    /**
     * 主动让出领导权的公共 API。可从 REST 端点或管理工具调用。
     */
    public void yield() {
        yieldIfLeader();
    }

    // ── 主动让出（内部） ───────────────────────────────────────────────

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

    // ── 监听器辅助方法 ─────────────────────────────────────────────────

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
