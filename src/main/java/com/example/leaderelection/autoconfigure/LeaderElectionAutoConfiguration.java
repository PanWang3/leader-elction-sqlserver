package com.example.leaderelection.autoconfigure;

import com.example.leaderelection.config.LeaderElectionLifecycle;
import com.example.leaderelection.config.LeaderElectionProperties;
import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.repository.LeaderElectionRepository;
import com.example.leaderelection.scheduler.LeaderElectionScheduler;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 主节点选举核心自动配置。
 * <p>
 * 当 classpath 中存在 {@link JdbcTemplate} 时自动激活。
 * Bean 注册策略：使用 {@link ConditionalOnMissingBean} 确保
 * <ul>
 *   <li>消费方项目（无组件扫描到此包）：AutoConfiguration 创建所有 Bean</li>
 *   <li>本项目的独立运行模式（{@code @SpringBootApplication} 已扫描）：跳过，避免重复定义</li>
 * </ul>
 *
 * <h3>消费方配置示例</h3>
 * <pre>{@code
 * # application.yml
 * spring:
 *   datasource:
 *     url: jdbc:sqlserver://your-host:1433;databaseName=your_db
 *     username: sa
 *     password: ${DB_PASSWORD}
 *
 * leader-election:
 *   instance-id: ${HOSTNAME:server-1}
 *   lease-duration-seconds: 30
 *   heartbeat-interval-seconds: 10
 *   election-interval-seconds: 5
 * }</pre>
 *
 * @see LeaderElectionWebAutoConfiguration
 * @see LeaderElectionActuatorAutoConfiguration
 */
@AutoConfiguration
@ConditionalOnClass(JdbcTemplate.class)
@EnableScheduling
@EnableConfigurationProperties(LeaderElectionProperties.class)
public class LeaderElectionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionRepository leaderElectionRepository(JdbcTemplate jdbc) {
        return new LeaderElectionRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionService leaderElectionService(LeaderElectionProperties props,
                                                       LeaderElectionRepository repo) {
        return new LeaderElectionService(props, repo);
    }

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionScheduler leaderElectionScheduler(LeaderElectionService service,
                                                            LeaderElectionRepository repo,
                                                            LeaderElectionProperties props) {
        return new LeaderElectionScheduler(service, repo, props);
    }

    @Bean
    @ConditionalOnMissingBean
    public LeaderElectionLifecycle leaderElectionLifecycle(LeaderElectionService service) {
        return new LeaderElectionLifecycle(service);
    }
}
