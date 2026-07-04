package com.example.leaderelection.core;

/**
 * Current leadership state of this instance.
 */
public enum LeadershipState {

    /** We currently hold the lease — we are the leader. */
    LEADER,

    /** Another instance holds the lease — we are on standby. */
    FOLLOWER,

    /** The service has not yet started or has been stopped. */
    STOPPED
}
