package com.example.leaderelection;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 主节点选举应用 — 基于 SQL Server 的分布式主节点选举框架。
 * <p>
 * 每个实例通过共享的 SQL Server 表竞争领导权，使用乐观锁（CAS）机制。
 * 持有有效且未过期租约的实例即为主节点，其余实例处于待命状态并在每个周期重试。
 */
@SpringBootApplication
@EnableScheduling
public class LeaderElectionApplication {

    public static void main(String[] args) {
        SpringApplication.run(LeaderElectionApplication.class, args);
    }
}
