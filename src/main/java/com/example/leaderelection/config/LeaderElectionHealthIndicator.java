package com.example.leaderelection.config;

import com.example.leaderelection.core.LeaderElectionService;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * 通过 Spring Boot Actuator 的 /actuator/health 端点暴露领导权状态。
 * <p>
 * 健康检查返回值：
 * <ul>
 *   <li>{@code UP} — 当前实例为主节点。</li>
 *   <li>{@code OUT_OF_SERVICE} — 当前实例为从节点（健康，但不是主节点）。</li>
 *   <li>{@code DOWN} — 选举引擎已停止。</li>
 * </ul>
 * <p>
 * 可用于负载均衡器 / Kubernetes 就绪探针 — 仅将流量路由到主节点。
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
