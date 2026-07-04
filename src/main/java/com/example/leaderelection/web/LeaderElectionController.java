package com.example.leaderelection.web;

import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.core.LeaderLease;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Lightweight REST API for inspecting and managing the election state.
 */
@RestController
@RequestMapping("/api/election")
public class LeaderElectionController {

    private final LeaderElectionService service;

    public LeaderElectionController(LeaderElectionService service) {
        this.service = service;
    }

    // ── Read endpoints ───────────────────────────────────────────────

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("state", service.getState().name());
        result.put("isLeader", service.isLeader());

        Optional<LeaderLease> lease = service.getCurrentLease();
        lease.ifPresent(l -> {
            Map<String, Object> leaseMap = new LinkedHashMap<>();
            leaseMap.put("version", l.getVersion());
            leaseMap.put("instanceId", l.getInstanceId());
            leaseMap.put("expiresAt", l.getExpiresAt().toString());
            leaseMap.put("lastHeartbeatAt", l.getLastHeartbeatAt().toString());
            result.put("lease", leaseMap);
        });

        // Also show who the DB says the current leader is
        service.findCurrentLeader().ifPresent(l -> {
            Map<String, Object> leaderMap = new LinkedHashMap<>();
            leaderMap.put("instanceId", l.getInstanceId());
            leaderMap.put("expiresAt", l.getExpiresAt().toString());
            result.put("currentLeader", leaderMap);
        });

        return result;
    }

    @GetMapping("/state")
    public String state() {
        return service.getState().name();
    }

    @GetMapping("/is-leader")
    public Map<String, Boolean> isLeader() {
        return Map.of("isLeader", service.isLeader());
    }

    // ── Write / admin endpoints ───────────────────────────────────────

    /**
     * Force a specific instance to become the leader.
     * <p>
     * This atomically revokes the current lease (if any) and grants a fresh
     * lease to the designated instance. The target instance will discover
     * its leadership on its next election tick.
     * <p>
     * Call this on ANY instance — it does not need to be the current
     * leader or the target.
     *
     * @param instanceId the instance that should become leader
     */
    @PostMapping("/force-leader")
    public ResponseEntity<Map<String, Object>> forceLeader(@RequestParam String instanceId) {
        boolean success = service.forceLeader(instanceId);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", success);
        body.put("designatedLeader", instanceId);

        if (success) {
            service.findCurrentLeader().ifPresent(l -> {
                body.put("currentLeader", l.getInstanceId());
                body.put("expiresAt", l.getExpiresAt().toString());
            });
            return ResponseEntity.ok(body);
        } else {
            body.put("message", "Failed to force leadership. Check that the target instanceId is valid.");
            return ResponseEntity.internalServerError().body(body);
        }
    }

    /**
     * Make the receiving instance the leader.
     * <p>
     * Convenience endpoint — equivalent to
     * {@code POST /api/election/force-leader?instanceId=<this-instance>}.
     */
    @PostMapping("/elect-me")
    public ResponseEntity<Map<String, Object>> electMe() {
        boolean success = service.electMe();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", success);

        if (success) {
            body.put("leader", service.getCurrentLease()
                    .map(LeaderLease::getInstanceId).orElse("unknown"));
            return ResponseEntity.ok(body);
        } else {
            body.put("message", "Failed to elect self as leader.");
            return ResponseEntity.internalServerError().body(body);
        }
    }

    /**
     * Voluntarily yield leadership. This instance will become a follower.
     */
    @PostMapping("/yield")
    public ResponseEntity<Map<String, Object>> yield() {
        service.yield();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("state", service.getState().name());
        body.put("message", "Leadership yielded. This instance is now a follower.");
        return ResponseEntity.ok(body);
    }
}
