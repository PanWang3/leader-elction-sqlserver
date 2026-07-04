package com.example.leaderelection.scheduler;

import com.example.leaderelection.config.LeaderElectionProperties;
import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.repository.LeaderElectionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

/**
 * 驱动选举周期和定期清理的调度器。
 * <p>
 * 包含三个独立的调度任务：
 * <ol>
 *   <li><b>心跳周期</b> — 按 {@code heartbeatIntervalSeconds} 频率触发。
 *       仅主节点执行；从节点跳过。</li>
 *   <li><b>选举周期</b> — 按 {@code electionIntervalSeconds} 频率触发。
 *       仅从节点执行；主节点跳过。</li>
 *   <li><b>清理任务</b> — 低频清理已长期过期的行记录。</li>
 * </ol>
 * <p>
 * 这种分离设计允许主节点以较高频率发送心跳（如每 5 秒），
 * 而从节点以较低频率轮询（如每 15 秒），以减少数据库负载。
 */
@Slf4j
@Component
public class LeaderElectionScheduler {

    private final LeaderElectionService service;
    private final LeaderElectionRepository repo;
    private final LeaderElectionProperties props;

    public LeaderElectionScheduler(LeaderElectionService service,
                                    LeaderElectionRepository repo,
                                    LeaderElectionProperties props) {
        this.service = service;
        this.repo = repo;
        this.props = props;
    }

    /**
     * 心跳 — 仅主节点执行。刷新租约以防止过期。
     */
    @Scheduled(fixedRateString = "#{leaderElectionProperties.heartbeatIntervalSeconds * 1000L}")
    public void heartbeatTick() {
        try {
            service.heartbeat();
        } catch (Exception e) {
            log.error("Unhandled error in heartbeat tick", e);
        }
    }

    /**
     * 选举 — 仅从节点执行。尝试获取租约。
     */
    @Scheduled(fixedRateString = "#{leaderElectionProperties.electionIntervalSeconds * 1000L}")
    public void electionTick() {
        try {
            service.tryElect();
        } catch (Exception e) {
            log.error("Unhandled error in election tick", e);
        }
    }

    /**
     * 清理任务 — 删除已过期超过 2 倍租约时长的行记录
     * （留有充足的窗口，避免误删对诊断有用的行）。
     */
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    public void housekeeping() {
        try {
            Instant cutoff = Instant.now()
                    .minus(props.getLeaseDurationSeconds() * 2L, ChronoUnit.SECONDS);
            int deleted = repo.deleteExpiredLeases(props.getTableName(), cutoff);
            if (deleted > 0) {
                log.info("Housekeeping: deleted {} expired lease rows", deleted);
            }
        } catch (Exception e) {
            log.error("Unhandled error during housekeeping", e);
        }
    }
}
