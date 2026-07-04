package com.example.leaderelection.config;

import com.example.leaderelection.core.LeaderElectionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;

/**
 * 生命周期钩子 — 在应用完全就绪后启动选举引擎，
 * 并在优雅关闭时主动让出领导权。
 */
@Slf4j
@Configuration
public class LeaderElectionLifecycle {

    private final LeaderElectionService service;

    public LeaderElectionLifecycle(LeaderElectionService service) {
        this.service = service;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        service.start();
    }

    @EventListener(ContextClosedEvent.class)
    public void onShutdown() {
        service.stop();
    }
}
