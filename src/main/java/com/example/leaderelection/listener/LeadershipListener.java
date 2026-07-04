package com.example.leaderelection.listener;

import com.example.leaderelection.core.LeaderLease;

/**
 * 用于响应领导权变更的回调接口。
 * <p>
 * 将实现类注册为 Spring Bean — 当本实例成为主节点或失去领导权时，
 * 它们会被自动调用。
 * <p>
 * <b>重要：</b>回调在调度器线程上同步执行。
 * 请将耗时操作提交到自己的线程池中处理。
 */
public interface LeadershipListener {

    /**
     * 当本实例成为主节点时调用。
     * 提供具体的 {@link LeaderLease} 对象，方便监听器检查租约元数据
     * （版本号、过期时间等）。
     *
     * @param lease 刚获取到的租约
     */
    default void onLeaderAcquired(LeaderLease lease) {
        // 空实现 — 子类按需覆盖
    }

    /**
     * 当本实例失去领导权时调用（主动让出、心跳失败、
     * 关闭或被其他实例抢占）。
     */
    default void onLeaderLost() {
        // 空实现 — 子类按需覆盖
    }

    /**
     * 在作为主节点期间的每次心跳刷新成功时调用。
     * 适用于必须周期性执行的轻量级主节点专属工作。
     */
    default void onHeartbeatSuccess(LeaderLease lease) {
        // 空实现 — 子类按需覆盖
    }
}
