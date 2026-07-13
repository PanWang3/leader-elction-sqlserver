package com.example.leaderelection.web;

import com.example.leaderelection.core.LeaderElectionService;
import com.example.leaderelection.core.LeaderLease;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 用于查看和管理选举状态的轻量级 REST API。
 * <p>
 * 此类由 {@link com.example.leaderelection.autoconfigure.LeaderElectionWebAutoConfiguration}
 * 在 Web 环境中按需实例化。
 */
@RestController
@RequestMapping("/api/election")
public class LeaderElectionController {

    private final LeaderElectionService service;

    public LeaderElectionController(LeaderElectionService service) {
        this.service = service;
    }

    // ── 只读端点 ───────────────────────────────────────────────────────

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

        // 同时展示数据库中记录的当前主节点信息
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

    // ── 写入 / 管理端点 ───────────────────────────────────────────────

    /**
     * 强制指定实例成为主节点。
     * <p>
     * 此操作原子性地撤销当前租约（如果存在）并为指定实例授予新租约。
     * 目标实例将在其下一次选举周期中发现自己的领导权。
     * <p>
     * 可在任意实例上调用 — 无需是当前主节点或目标实例。
     *
     * @param instanceId 应成为主节点的实例标识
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
     * 将接收请求的实例推举为主节点。
     * <p>
     * 便捷端点 — 等效于
     * {@code POST /api/election/force-leader?instanceId=<当前实例>}。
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
     * 主动让出领导权。本实例将成为从节点。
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
