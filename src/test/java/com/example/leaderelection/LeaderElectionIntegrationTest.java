package com.example.leaderelection;

import com.example.leaderelection.config.LeaderElectionProperties;
import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.core.LeaderLease;
import com.example.leaderelection.core.LeadershipState;
import com.example.leaderelection.repository.LeaderElectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class LeaderElectionIntegrationTest {

    @Autowired
    private LeaderElectionRepository repo;

    @Autowired
    private LeaderElectionProperties props;

    private LeaderElectionService service;

    @BeforeEach
    void setUp() {
        service = new LeaderElectionService(props, repo);
        service.start();
    }

    // ── 基本生命周期 ──────────────────────────────────────────────────

    @Test
    @DisplayName("当不存在租约时应成功获取领导权")
    void shouldAcquireLeadershipWhenTableIsEmpty() {
        // When
        service.tryElect();

        // Then
        assertThat(service.isLeader()).isTrue();
        assertThat(service.getCurrentLease()).isPresent();
    }

    @Test
    @DisplayName("当其他实例持有有效租约时不应获取领导权")
    void shouldNotAcquireWhenAnotherInstanceIsLeader() {
        // Given — 其他实例先获取
        LeaderElectionService otherService = new LeaderElectionService(
                propsWithId("other-instance"), repo);
        otherService.start();
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // When — 我们尝试
        service.tryElect();

        // Then
        assertThat(service.isLeader()).isFalse();
    }

    @Test
    @DisplayName("租约过期后应能接管领导权")
    void shouldTakeOverAfterLeaseExpires() throws Exception {
        // Given — 其他实例是主节点
        LeaderElectionProperties otherProps = propsWithId("other-instance");
        LeaderElectionService otherService = new LeaderElectionService(otherProps, repo);
        otherService.start();
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // When — 租约过期后我们尝试获取
        long sleepMs = (props.getLeaseDurationSeconds() + 1) * 1000L;
        Thread.sleep(sleepMs);

        service.tryElect();

        // Then
        assertThat(service.isLeader()).isTrue();
        assertThat(service.getCurrentLease()).isPresent();
    }

    // ── 心跳 ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("心跳应能延长租约")
    void heartbeatShouldExtendLease() throws Exception {
        // Given
        service.tryElect();
        assertThat(service.isLeader()).isTrue();
        LeaderLease leaseBefore = service.getCurrentLease().orElseThrow();
        long versionBefore = leaseBefore.getVersion();

        // When — 稍等片刻后发送心跳
        Thread.sleep(500);
        service.heartbeat();

        // Then
        LeaderLease leaseAfter = service.getCurrentLease().orElseThrow();
        assertThat(leaseAfter.getVersion()).isGreaterThan(versionBefore);
        assertThat(leaseAfter.getExpiresAt()).isAfter(leaseBefore.getExpiresAt());
    }

    @Test
    @DisplayName("被其他实例抢占后心跳应失败")
    void heartbeatShouldFailWhenPreempted() throws Exception {
        // Given — 我们是主节点
        service.tryElect();
        assertThat(service.isLeader()).isTrue();

        // When — 其他实例接管（通过直接操作仓库模拟）
        LeaderElectionProperties otherProps = propsWithId("other-instance");
        LeaderElectionService otherService = new LeaderElectionService(otherProps, repo);
        otherService.start();
        // 让我们的租约过期，以便其他实例可以获取
        Thread.sleep((props.getLeaseDurationSeconds() + 1) * 1000L);
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // Then — 我们的心跳应失败
        service.heartbeat();
        assertThat(service.isLeader()).isFalse();
    }

    // ── 领导权生命周期事件 ────────────────────────────────────────────

    @Test
    @DisplayName("成为主节点时应触发 onLeaderAcquired")
    void shouldFireOnLeaderAcquired() throws Exception {
        // Given
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<LeaderLease> captured = new AtomicReference<>();
        service.addListener(new com.example.leaderelection.listener.LeadershipListener() {
            @Override
            public void onLeaderAcquired(LeaderLease lease) {
                captured.set(lease);
                latch.countDown();
            }
        });

        // When
        service.tryElect();

        // Then
        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(captured.get()).isNotNull();
        assertThat(captured.get().getInstanceId()).isEqualTo(props.getInstanceId());
    }

    @Test
    @DisplayName("让出领导权时应触发 onLeaderLost")
    void shouldFireOnLeaderLost() throws Exception {
        // Given
        service.tryElect();
        assertThat(service.isLeader()).isTrue();

        CountDownLatch latch = new CountDownLatch(1);
        service.addListener(new com.example.leaderelection.listener.LeadershipListener() {
            @Override
            public void onLeaderLost() {
                latch.countDown();
            }
        });

        // When
        service.stop();

        // Then
        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(service.getState()).isEqualTo(LeadershipState.STOPPED);
    }

    // ── 当前主节点查询 ────────────────────────────────────────────────

    @Test
    @DisplayName("应能从数据库查询当前主节点")
    void shouldReturnCurrentLeaderFromDatabase() {
        // Given
        service.tryElect();
        assertThat(service.isLeader()).isTrue();

        // When
        Optional<LeaderLease> leader = service.findCurrentLeader();

        // Then
        assertThat(leader).isPresent();
        assertThat(leader.get().getInstanceId()).isEqualTo(props.getInstanceId());
    }

    // ── 辅助方法 ──────────────────────────────────────────────────────

    private LeaderElectionProperties propsWithId(String instanceId) {
        LeaderElectionProperties p = new LeaderElectionProperties();
        p.setInstanceId(instanceId);
        p.setLeaseDurationSeconds(props.getLeaseDurationSeconds());
        p.setHeartbeatIntervalSeconds(props.getHeartbeatIntervalSeconds());
        p.setElectionIntervalSeconds(props.getElectionIntervalSeconds());
        p.setElectionGroup(props.getElectionGroup());
        p.setTableName(props.getTableName());
        return p;
    }
}
