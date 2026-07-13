package com.example.leaderelection;

import com.example.leaderelection.listener.DemoLeadershipListener;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 主节点选举应用 — 基于 SQL Server 的分布式主节点选举框架。
 * <p>
 * 每个实例通过共享的 SQL Server 表竞争领导权，使用乐观锁（CAS）机制。
 * 持有有效且未过期租约的实例即为主节点，其余实例处于待命状态并在每个周期重试。
 * <p>
 * <b>作为 library 使用时：</b>消费方无需引入此启动类，
 * 自动配置由 {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}
 * 中的 {@code LeaderElectionAutoConfiguration} 接管。
 */
@SpringBootApplication
@EnableScheduling
public class LeaderElectionApplication {

    public static void main(String[] args) {
        SpringApplication.run(LeaderElectionApplication.class, args);
    }

    /**
     * 演示用监听器 Bean — 仅在独立运行 Demo 时注册。
     * 消费方项目应替换为自己的 {@link com.example.leaderelection.listener.LeadershipListener} 实现。
     */
    @Bean
    public DemoLeadershipListener demoLeadershipListener() {
        return new DemoLeadershipListener();
    }
}
