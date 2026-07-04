package com.example.leaderelection.core;

/**
 * 当前实例的领导权状态。
 */
public enum LeadershipState {

    /** 当前持有租约 — 我们是主节点。 */
    LEADER,

    /** 其他实例持有租约 — 我们处于待命状态。 */
    FOLLOWER,

    /** 服务尚未启动或已停止。 */
    STOPPED
}
