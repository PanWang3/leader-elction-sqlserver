package com.example.leaderelection.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration properties for leader election behavior.
 * <p>
 * Every instance MUST have a unique {@code instanceId} — typically the hostname,
 * an environment variable, or a pod name in Kubernetes.
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "leader-election")
public class LeaderElectionProperties {

    /** Unique identifier for this instance (hostname / pod name / env var). */
    private String instanceId = defaultInstanceId();

    /**
     * How long a lease lives before it is considered expired (seconds).
     * A leader that crashes will be automatically replaced after this window.
     */
    private int leaseDurationSeconds = 30;

    /**
     * How often the leader refreshes its lease (seconds).
     * Must be strictly less than {@code leaseDurationSeconds}.
     */
    private int heartbeatIntervalSeconds = 10;

    /**
     * How often a non-leader tries to acquire the lease (seconds).
     */
    private int electionIntervalSeconds = 5;

    /**
     * Name of the election "group" — allows multiple independent elections
     * to share the same database table. Defaults to "DEFAULT".
     */
    private String electionGroup = "DEFAULT";

    // ── Table configuration ──────────────────────────────────────────

    /** Table name for the leader election lease records. */
    private String tableName = "leader_election_lease";

    private static String defaultInstanceId() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        }
    }
}
