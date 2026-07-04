package com.example.leaderelection.config;

import com.example.leaderelection.core.LeaderElectionService;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Exposes leadership status via Spring Boot Actuator's /actuator/health.
 * <p>
 * The health check returns:
 * <ul>
 *   <li>{@code UP} when we are the leader.</li>
 *   <li>{@code OUT_OF_SERVICE} when we are a follower (healthy, but not the leader).</li>
 *   <li>{@code DOWN} when the engine is stopped.</li>
 * </ul>
 * <p>
 * This is useful for load-balancer / Kubernetes readiness probes —
 * route traffic only to the leader.
 */
@Component
public class LeaderElectionHealthIndicator implements HealthIndicator {

    private final LeaderElectionService service;

    public LeaderElectionHealthIndicator(LeaderElectionService service) {
        this.service = service;
    }

    @Override
    public Health health() {
        return switch (service.getState()) {
            case LEADER -> Health.up()
                    .withDetail("instanceId", service.getCurrentLease()
                            .map(l -> l.getInstanceId()).orElse("unknown"))
                    .withDetail("role", "leader")
                    .build();
            case FOLLOWER -> Health.outOfService()
                    .withDetail("role", "follower")
                    .build();
            case STOPPED -> Health.down()
                    .withDetail("role", "stopped")
                    .build();
        };
    }
}
