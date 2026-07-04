package com.example.leaderelection.listener;

import com.example.leaderelection.core.LeaderLease;

/**
 * Callback interface for reacting to leadership changes.
 * <p>
 * Register implementations as Spring beans — they will be invoked
 * automatically when this instance becomes leader or loses leadership.
 * <p>
 * <b>Important:</b> callbacks are invoked synchronously on the scheduler
 * thread. Offload heavy work to your own executor.
 */
public interface LeadershipListener {

    /**
     * Called when this instance becomes the leader.
     * A concrete {@link LeaderLease} is provided so listeners can inspect
     * the lease metadata (version, expiry, etc.).
     *
     * @param lease the lease we just acquired
     */
    default void onLeaderAcquired(LeaderLease lease) {
        // no-op — override to react
    }

    /**
     * Called when this instance loses leadership (voluntary yield,
     * heartbeat failure, shutdown, or preemption by another instance).
     */
    default void onLeaderLost() {
        // no-op — override to react
    }

    /**
     * Called on every election tick while we are the leader and the
     * heartbeat refresh succeeds. Useful for lightweight leader-only
     * work that must run periodically.
     */
    default void onHeartbeatSuccess(LeaderLease lease) {
        // no-op — override to react
    }
}
