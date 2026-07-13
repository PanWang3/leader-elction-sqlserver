package com.example.leaderelection.autoconfigure;

import com.example.leaderelection.config.LeaderElectionHealthIndicator;
import com.example.leaderelection.core.LeaderElectionService;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Actuator 健康检查自动配置（可选）。
 * <p>
 * 仅当 classpath 中存在 {@link HealthIndicator}（即引入了
 * spring-boot-starter-actuator）时激活。
 * <p>
 * 激活后在 {@code /actuator/health} 中返回：
 * <ul>
 *   <li>{@code UP} — 当前实例是 Leader</li>
 *   <li>{@code OUT_OF_SERVICE} — 当前实例是 Follower</li>
 *   <li>{@code DOWN} — 选举引擎已停止</li>
 * </ul>
 * <p>
 * 不引入 spring-boot-starter-actuator 的消费方不受影响。
 */
@AutoConfiguration
@ConditionalOnClass(HealthIndicator.class)
public class LeaderElectionActuatorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionHealthIndicator leaderElectionHealthIndicator(LeaderElectionService service) {
        return new LeaderElectionHealthIndicator(service);
    }
}
