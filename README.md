# Leader Election — SQL Server 分布式选主

基于 **SQL Server** 的轻量级分布式 Leader Election 框架，无需 Redis、ZooKeeper 等额外中间件，仅依赖已有的 SQL Server 即可实现多服务实例间的自动选主与故障转移。

## 特性

| 特性 | 说明 |
|---|---|
| **零额外依赖** | 仅需 SQL Server，无需 Redis / ZooKeeper / etcd / Consul |
| **原子 CAS 操作** | 基于 `MERGE … OUTPUT` 和 `UPDATE … WHERE version = ?` 实现无锁竞争的乐观锁选主 |
| **租约过期自动切换** | Leader 崩溃后，租约在 TTL 内自动过期，Follower 无缝接管 |
| **心跳续约** | Leader 定期刷新租约，防止被误判为失效 |
| **强制指定 Leader** | 提供 REST API 可手动将任意实例提升为 Leader，运维利器 |
| **优雅退出** | 实例关闭时主动释放租约，其他实例可立即接管，无需等待 TTL |
| **多选举组共存** | 通过 `election_group` 字段分区，一张表支持多组独立的选举 |
| **事件驱动回调** | `LeadershipListener` 接口解耦业务逻辑，Leader 获取/丢失/心跳时自动回调 |
| **Spring Boot Actuator** | 暴露 `/actuator/health` 显示 Leader/Follower 状态，可直接对接 K8s 就绪探针 |
| **H2 兼容测试** | 测试环境使用 H2（MSSQL 兼容模式），无需真实 SQL Server |
| **运维清理** | 定时清理过期租约行，防止表膨胀 |
| **第三方库引用** | Spring Boot AutoConfiguration 自动装配，消费方零代码配置即可集成 |

## 作为第三方库使用

本项目可直接作为 Maven 依赖引入到任何 Spring Boot 3.2+ 项目中，无需复制代码。

### 1. 添加依赖

**Maven:**

```xml
<dependency>
    <groupId>com.example</groupId>
    <artifactId>leader-election</artifactId>
    <version>1.0.0</version>
</dependency>
```

**Gradle:**

```groovy
implementation 'com.example:leader-election:1.0.0'
```

### 2. 引入必需的运行时依赖

框架核心依赖 `spring-boot-starter-jdbc` 和 SQL Server 驱动。按需引入可选模块：

```xml
<!-- 必需：数据库连接 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>

<!-- 必需：SQL Server JDBC 驱动 -->
<dependency>
    <groupId>com.microsoft.sqlserver</groupId>
    <artifactId>mssql-jdbc</artifactId>
</dependency>

<!-- 可选：REST API（/api/election/* 端点） -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
</dependency>

<!-- 可选：Actuator 健康检查（/actuator/health 显示 Leader 状态） -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

### 3. 配置

```yaml
# application.yml
spring:
  datasource:
    url: jdbc:sqlserver://your-host:1433;databaseName=your_db;encrypt=true;trustServerCertificate=true
    username: sa
    password: ${DB_PASSWORD}

leader-election:
  instance-id: ${HOSTNAME:server-1}
  lease-duration-seconds: 30
  heartbeat-interval-seconds: 10
  election-interval-seconds: 5
```

**无需任何 Java 代码** — Spring Boot AutoConfiguration 自动装配所有 Bean。

### 4. 实现业务回调

```java
@Component
public class MyLeaderListener implements LeadershipListener {

    @Override
    public void onLeaderAcquired(LeaderLease lease) {
        // 成为 Leader：启动定时任务、消费队列……
    }

    @Override
    public void onLeaderLost() {
        // 失去 Leader：停止定时任务、排空队列……
    }
}
```

### 5. 查询当前状态

```java
@Autowired
private LeaderElectionService electionService;

// 判断当前实例是否是 Leader
if (electionService.isLeader()) {
    // 执行 Leader 专属逻辑
}

// 查询谁是当前 Leader
Optional<LeaderLease> leader = electionService.findCurrentLeader();
```

### 自动装配机制

引入依赖后，框架通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 自动注册以下配置类：

| 自动配置类 | 激活条件 | 提供的 Bean |
|---|---|---|
| `LeaderElectionAutoConfiguration` | classpath 存在 `JdbcTemplate` | `LeaderElectionRepository`、`LeaderElectionService`、`LeaderElectionScheduler`、`LeaderElectionLifecycle` |
| `LeaderElectionWebAutoConfiguration` | 存在 `spring-boot-starter-web` + Servlet 环境 | `LeaderElectionController`（REST API） |
| `LeaderElectionActuatorAutoConfiguration` | 存在 `spring-boot-starter-actuator` | `LeaderElectionHealthIndicator`（健康检查） |

所有 Bean 使用 `@ConditionalOnMissingBean`，消费方可通过声明同名 Bean 覆盖默认实现。

---

## 架构

```
┌──────────────────┐     ┌──────────────────┐     ┌──────────────────┐
│   实例 A          │     │   实例 B (Leader) │     │   实例 C          │
│   host-a         │     │   host-b         │     │   host-c         │
│   角色: FOLLOWER │     │   角色: LEADER    │     │   角色: FOLLOWER │
└────────┬─────────┘     └────────┬─────────┘     └────────┬─────────┘
         │                        │                        │
         │  tryAcquireLease()     │  refreshLease()        │  tryAcquireLease()
         │  (失败 — 租约有效)     │  (成功 — 续约版本+1)   │  (失败 — 租约有效)
         ▼                        ▼                        ▼
┌─────────────────────────────────────────────────────────────────────┐
│                          SQL Server                                 │
│  ┌───────────────────────────────────────────────────────────────┐  │
│  │  leader_election_lease                                        │  │
│  │  ┌────────────────┬─────────────┬────────┬──────────────────┐ │  │
│  │  │ election_group │ instance_id │version │    expires_at    │ │  │
│  │  ├────────────────┼─────────────┼────────┼──────────────────┤ │  │
│  │  │ DEFAULT        │ host-a      │   12   │ 22:00:28 (过期)  │ │  │
│  │  │ DEFAULT        │ host-b      │   15   │ 22:01:45 (有效)  │ │  │
│  │  │ DEFAULT        │ host-c      │    8   │ 22:00:10 (过期)  │ │  │
│  │  └────────────────┴─────────────┴────────┴──────────────────┘ │  │
│  │  => 当前 Leader: host-b (version=15, 未过期, 版本最高)        │  │
│  └───────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────┘
```

### 核心流程

```
实例启动
  │
  ▼
确保表存在 ──► doAcquire()
                   │
          ┌────────┴────────┐
          ▼                 ▼
    获取成功              获取失败
    成为 LEADER           保持 FOLLOWER
          │                   │
          ▼                   ▼
    ┌─ 心跳循环 ─┐     选举重试循环
    │ refresh()  │      tryAcquire()
    │ 成功? 是 → │      成功? ──► 成为 LEADER
    │ 失败 → ────┼──► 降级为 FOLLOWER
    └────────────┘
```

## 快速开始

### 1. 环境要求

- JDK 17+
- SQL Server 2016+（或 Azure SQL Database）
- Maven 3.8+

### 2. 创建数据库表

首次使用前，在 SQL Server 中执行 DDL：

```sql
-- 直接执行 src/main/resources/schema.sql 中的内容
-- 或者让应用自动创建（见下方配置）
```

表结构会自动创建（应用启动时调用 `ensureTableExists()`），也可以手动执行 `schema.sql`。

### 3. 配置数据库连接

```yaml
# application.yml
spring:
  datasource:
    url: jdbc:sqlserver://your-host:1433;databaseName=your_db;encrypt=true;trustServerCertificate=true
    username: sa
    password: ${DB_PASSWORD}

leader-election:
  instance-id: ${HOSTNAME:server-1}    # 每个实例必须唯一
  lease-duration-seconds: 30            # 租约 TTL（Leader 崩溃后多久被接管）
  heartbeat-interval-seconds: 10        # Leader 心跳间隔（必须 < lease-duration）
  election-interval-seconds: 5          # Follower 重试间隔
  election-group: DEFAULT               # 选举组名（多组选举时区分用）
```

### 4. 启动实例

```bash
# 实例 1
java -jar leader-election.jar --leader-election.instance-id=server-1

# 实例 2
java -jar leader-election.jar --leader-election.instance-id=server-2

# 实例 3
java -jar leader-election.jar --leader-election.instance-id=server-3
```

最先启动的实例将获得 Leader，其余为 Follower。

## REST API

| 端点 | 方法 | 说明 |
|---|---|---|
| `/api/election/status` | GET | 完整状态：本实例角色、当前 Leader、租约详情 |
| `/api/election/state` | GET | 返回 `LEADER` / `FOLLOWER` / `STOPPED` |
| `/api/election/is-leader` | GET | `{"isLeader": true}` |
| `/api/election/force-leader?instanceId=X` | POST | **强制指定 X 成为 Leader** |
| `/api/election/elect-me` | POST | **强制当前实例成为 Leader** |
| `/api/election/yield` | POST | **主动让出 Leader 角色** |

### 使用示例

```bash
# 查看当前状态
curl http://server-1:8080/api/election/status

# 强制 server-3 成为 Leader（可在任意实例上调用）
curl -X POST "http://server-1:8080/api/election/force-leader?instanceId=server-3"

# 让当前实例立即成为 Leader
curl -X POST http://server-1:8080/api/election/elect-me

# 主动让位
curl -X POST http://server-1:8080/api/election/yield
```

## 业务集成

实现 `LeadershipListener` 接口，注册为 Spring Bean 即可：

```java
@Component
public class MyBusinessListener implements LeadershipListener {

    @Override
    public void onLeaderAcquired(LeaderLease lease) {
        // 成为 Leader：启动定时任务、消费队列、开启功能开关……
        log.info("I am the leader now! Starting job scheduler...");
        jobScheduler.start();
    }

    @Override
    public void onLeaderLost() {
        // 失去 Leader：停止定时任务、排空队列、关闭功能开关……
        log.warn("Lost leadership! Stopping job scheduler...");
        jobScheduler.stop();
    }

    @Override
    public void onHeartbeatSuccess(LeaderLease lease) {
        // 心跳成功（仍然是 Leader），可用于轻量级定期任务
    }
}
```

## 健康检查 & K8s 集成

`/actuator/health` 返回：

```json
// Leader 实例
{ "status": "UP",     "details": { "role": "leader",   "instanceId": "server-2" } }

// Follower 实例
{ "status": "OUT_OF_SERVICE", "details": { "role": "follower" } }
```

可直接配置为 K8s 就绪探针，将流量仅路由到 Leader：

```yaml
readinessProbe:
  httpGet:
    path: /actuator/health
    port: 8080
```

## 配置参数参考

| 参数 | 默认值 | 说明 |
|---|---|---|
| `leader-election.instance-id` | 本机主机名 | 实例唯一标识，K8s 中建议用 Pod 名 |
| `leader-election.lease-duration-seconds` | `30` | 租约有效期（秒）。Leader 崩溃后，最多等待此时间后被接管 |
| `leader-election.heartbeat-interval-seconds` | `10` | Leader 心跳间隔（秒）。**必须 < lease-duration**，建议设为 lease-duration 的 1/3 |
| `leader-election.election-interval-seconds` | `5` | Follower 竞选间隔（秒）。越短则接管越快，但 DB 压力越大 |
| `leader-election.election-group` | `DEFAULT` | 选举组名。同一张表可运行多组独立选举 |
| `leader-election.table-name` | `leader_election_lease` | 租约表名，可自定义 |

### 调优建议

| 场景 | 推荐配置 |
|---|---|
| **低延迟故障转移** | `lease-duration=15`, `heartbeat=5`, `election=3` |
| **低 DB 负载** | `lease-duration=60`, `heartbeat=20`, `election=15` |
| **均衡**（默认） | `lease-duration=30`, `heartbeat=10`, `election=5` |

## 运行测试

```bash
# 测试使用 H2 内存数据库（MSSQL 兼容模式），无需外部数据库
mvn test
```

## 注意事项

1. **时钟同步** — 所有实例的时钟应保持同步（NTP），租约基于绝对 UTC 时间判断过期。
2. **心跳间隔 < 租约 TTL** — 若心跳间隔大于等于 TTL，Leader 会在续约成功前就被判定为过期，导致频繁切换。
3. **数据库连接池** — 默认 HikariPool 最大 5 连接，多实例共享同一数据库时注意不要耗尽连接。
4. **事务隔离级别** — 默认 READ COMMITTED 即可保证正确性。`MERGE` 中的 `HOLDLOCK` 提示和 `DELETE … WITH (HOLDLOCK)` 用于防止极小概率的竞态条件。
5. **强制指定 Leader** — 调用 `force-leader` 会立即撤销当前 Leader 的租约。目标实例的下一次心跳 tick 将发现自己不再是 Leader，并触发 `onLeaderLost()` 回调。

## 许可证

MIT
