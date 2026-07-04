package com.example.leaderelection.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 主节点选举行为配置属性。
 * <p>
 * 每个实例必须具有唯一的 {@code instanceId} — 通常使用主机名、
 * 环境变量或 Kubernetes 中的 Pod 名称。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "leader-election")
public class LeaderElectionProperties {

    /** 当前实例的唯一标识（主机名 / Pod 名称 / 环境变量）。 */
    private String instanceId = defaultInstanceId();

    /**
     * 租约有效期（秒），超时后视为过期。
     * 崩溃的主节点将在此时间窗口后被自动替换。
     */
    private int leaseDurationSeconds = 30;

    /**
     * 主节点刷新租约的心跳间隔（秒）。
     * 必须严格小于 {@code leaseDurationSeconds}。
     */
    private int heartbeatIntervalSeconds = 10;

    /**
     * 非主节点尝试获取租约的选举间隔（秒）。
     */
    private int electionIntervalSeconds = 5;

    /**
     * 选举"组"名称 — 允许多个独立的选举共享同一张数据库表。
     * 默认值为 "DEFAULT"。
     */
    private String electionGroup = "DEFAULT";

    // ── 表配置 ────────────────────────────────────────────────────────

    /** 主节点选举租约记录表名称。 */
    private String tableName = "leader_election_lease";

    private static String defaultInstanceId() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        }
    }
}
