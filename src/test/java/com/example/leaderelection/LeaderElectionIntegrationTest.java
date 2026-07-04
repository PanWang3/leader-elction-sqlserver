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

    // ── Basic lifecycle ──────────────────────────────────────────────

    @Test
    @DisplayName("Should acquire leadership when no lease exists")
    void shouldAcquireLeadershipWhenTableIsEmpty() {
        // When
        service.tryElect();

        // Then
        assertThat(service.isLeader()).isTrue();
        assertThat(service.getCurrentLease()).isPresent();
    }

    @Test
    @DisplayName("Should not acquire leadership when another instance holds a valid lease")
    void shouldNotAcquireWhenAnotherInstanceIsLeader() {
        // Given — another instance acquires first
        LeaderElectionService otherService = new LeaderElectionService(
                propsWithId("other-instance"), repo);
        otherService.start();
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // When — we try
        service.tryElect();

        // Then
        assertThat(service.isLeader()).isFalse();
    }

    @Test
    @DisplayName("Should take over leadership after lease expires")
    void shouldTakeOverAfterLeaseExpires() throws Exception {
        // Given — another instance is leader
        LeaderElectionProperties otherProps = propsWithId("other-instance");
        LeaderElectionService otherService = new LeaderElectionService(otherProps, repo);
        otherService.start();
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // When — the lease expires and we try to acquire
        long sleepMs = (props.getLeaseDurationSeconds() + 1) * 1000L;
        Thread.sleep(sleepMs);

        service.tryElect();

        // Then
        assertThat(service.isLeader()).isTrue();
        assertThat(service.getCurrentLease()).isPresent();
    }

    // ── Heartbeat ────────────────────────────────────────────────────

    @Test
    @DisplayName("Heartbeat should extend the lease")
    void heartbeatShouldExtendLease() throws Exception {
        // Given
        service.tryElect();
        assertThat(service.isLeader()).isTrue();
        LeaderLease leaseBefore = service.getCurrentLease().orElseThrow();
        long versionBefore = leaseBefore.getVersion();

        // When — wait a bit then heartbeat
        Thread.sleep(500);
        service.heartbeat();

        // Then
        LeaderLease leaseAfter = service.getCurrentLease().orElseThrow();
        assertThat(leaseAfter.getVersion()).isGreaterThan(versionBefore);
        assertThat(leaseAfter.getExpiresAt()).isAfter(leaseBefore.getExpiresAt());
    }

    @Test
    @DisplayName("Heartbeat should fail when another instance preempts us")
    void heartbeatShouldFailWhenPreempted() throws Exception {
        // Given — we are leader
        service.tryElect();
        assertThat(service.isLeader()).isTrue();

        // When — another instance takes over (simulate by directly updating via repo)
        LeaderElectionProperties otherProps = propsWithId("other-instance");
        LeaderElectionService otherService = new LeaderElectionService(otherProps, repo);
        otherService.start();
        // Force expiry of our lease so other can take it
        Thread.sleep((props.getLeaseDurationSeconds() + 1) * 1000L);
        otherService.tryElect();
        assertThat(otherService.isLeader()).isTrue();

        // Then — our heartbeat should fail
        service.heartbeat();
        assertThat(service.isLeader()).isFalse();
    }

    // ── Leadership lifecycle events ──────────────────────────────────

    @Test
    @DisplayName("Should fire onLeaderAcquired when becoming leader")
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
    @DisplayName("Should fire onLeaderLost when yielding")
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

    // ── Current leader lookup ────────────────────────────────────────

    @Test
    @DisplayName("Should return current leader from database")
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

    // ── Helpers ──────────────────────────────────────────────────────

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
