package com.example.leaderelection.listener;

import com.example.leaderelection.core.LeaderLease;
import lombok.extern.slf4j.Slf4j;

/**
 * 演示用监听器，记录领导权转换日志。
 * <p>
 * 请将其替换为实际的业务逻辑 — 启动作业调度器、
 * 切换功能开关、分配资源等。
 * <p>
 * <b>注意：</b>此类为演示用途，不作为 Spring Bean 自动注册。
 * 在消费方项目中通过 {@code @Bean} 或 {@code @Component} 手动注册。
 */
@Slf4j
public class DemoLeadershipListener implements LeadershipListener {

    @Override
    public void onLeaderAcquired(LeaderLease lease) {
        log.info("===========================================");
        log.info(">>> I AM NOW THE LEADER <<<");
        log.info("    instanceId  : {}", lease.getInstanceId());
        log.info("    version     : {}", lease.getVersion());
        log.info("    expiresAt   : {}", lease.getExpiresAt());
        log.info("===========================================");

        // TODO: 在此处启动主节点专属工作。
        // 示例：
        //   - 启动定时任务
        //   - 开始处理共享队列
        //   - 接管外部资源
        //   - 启用功能开关
    }

    @Override
    public void onLeaderLost() {
        log.warn("===========================================");
        log.warn("<<< LEADERSHIP LOST >>>");
        log.warn("===========================================");

        // TODO: 在此处停止主节点专属工作。
        // 示例：
        //   - 停止定时任务
        //   - 排空并刷新进行中的队列
        //   - 释放外部资源
        //   - 关闭功能开关
    }

    @Override
    public void onHeartbeatSuccess(LeaderLease lease) {
        log.info("Heartbeat OK — I am still the leader (version={})", lease.getVersion());
    }
}
