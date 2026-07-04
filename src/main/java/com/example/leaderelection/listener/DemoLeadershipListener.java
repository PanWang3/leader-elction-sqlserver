package com.example.leaderelection.listener;

import com.example.leaderelection.core.LeaderLease;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Demo listener that logs leadership transitions.
 * <p>
 * Replace this with your actual business logic — start a job scheduler,
 * toggle a feature flag, provision resources, etc.
 */
@Slf4j
@Component
public class DemoLeadershipListener implements LeadershipListener {

    @Override
    public void onLeaderAcquired(LeaderLease lease) {
        log.info("===========================================");
        log.info(">>> I AM NOW THE LEADER <<<");
        log.info("    instanceId  : {}", lease.getInstanceId());
        log.info("    version     : {}", lease.getVersion());
        log.info("    expiresAt   : {}", lease.getExpiresAt());
        log.info("===========================================");

        // TODO: Start leader-only work here.
        // Examples:
        //   - Start a scheduled job
        //   - Begin processing a shared queue
        //   - Take ownership of external resources
        //   - Enable a feature flag
    }

    @Override
    public void onLeaderLost() {
        log.warn("===========================================");
        log.warn("<<< LEADERSHIP LOST >>>");
        log.warn("===========================================");

        // TODO: Stop leader-only work here.
        // Examples:
        //   - Stop the scheduled job
        //   - Drain and flush the in-flight queue
        //   - Release external resources
        //   - Disable a feature flag
    }

    @Override
    public void onHeartbeatSuccess(LeaderLease lease) {
        log.info("Heartbeat OK — I am still the leader (version={})", lease.getVersion());
    }
}
