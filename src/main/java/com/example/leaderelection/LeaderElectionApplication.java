package com.example.leaderelection;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Leader Election Application — SQL Server-based distributed leader election.
 * <p>
 * Each instance competes for leadership via a shared SQL Server table using
 * optimistic locking (CAS). The instance holding a valid, non-expired lease
 * is the leader. All other instances standby and retry on each tick.
 */
@SpringBootApplication
@EnableScheduling
public class LeaderElectionApplication {

    public static void main(String[] args) {
        SpringApplication.run(LeaderElectionApplication.class, args);
    }
}
