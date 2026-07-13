package com.example.leaderelection.autoconfigure;

import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.web.LeaderElectionController;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API 自动配置（可选）。
 * <p>
 * 仅当满足以下条件时激活：
 * <ol>
 *   <li>classpath 中存在 {@link RestController} 注解（即引入了 spring-boot-starter-web）</li>
 *   <li>当前是 Web 应用（Servlet 环境）</li>
 * </ol>
 * <p>
 * 激活后暴露以下端点：
 * <ul>
 *   <li>{@code GET  /api/election/status} — 完整选举状态</li>
 *   <li>{@code GET  /api/election/state} — LEADER / FOLLOWER / STOPPED</li>
 *   <li>{@code GET  /api/election/is-leader} — {"isLeader": true}</li>
 *   <li>{@code POST /api/election/force-leader?instanceId=X} — 强制指定 Leader</li>
 *   <li>{@code POST /api/election/elect-me} — 当前实例成为 Leader</li>
 *   <li>{@code POST /api/election/yield} — 主动让出 Leader</li>
 * </ul>
 * <p>
 * 不引入 spring-boot-starter-web 的消费方不受影响。
 */
@AutoConfiguration
@ConditionalOnClass(RestController.class)
@ConditionalOnWebApplication
public class LeaderElectionWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionController leaderElectionController(LeaderElectionService service) {
        return new LeaderElectionController(service);
    }
}
