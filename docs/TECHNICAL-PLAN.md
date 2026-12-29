# WiFiGuard

## Complete Technical Implementation Plan

**Project title:** Design and Development of a Centralized
Bluetooth-Based Distributed Wi-Fi Security Assessment System\
**Project name:** WiFiGuard\
**Document type:** Final project plan and technical implementation
specification\
**Version:** 1.0\
**Date:** 29 December 2026

------------------------------------------------------------------------

## 1. Executive Summary

WiFiGuard is an Android-based distributed security-assessment platform.
One Android phone acts as the central Host/Master, while other Android
phones join as Workers over Bluetooth Low Energy (BLE).

The Host manages worker registration, benchmarking, task scheduling,
progress monitoring, result verification, and session control. Workers
perform independent local computation and report aggregated progress and
results to the Host.

The password-candidate demonstration is restricted to a **local
router-authentication simulator** with test credentials. WiFiGuard must
not automate password guessing or authentication attempts against a real
router or any third-party Wi-Fi network. A physical router may be
assessed separately through authorized, non-guessing checks such as
configuration review, firmware review, device inventory, and
exposed-service inspection.

The design emphasizes dynamic worker participation, adaptive workload
distribution, measured performance, fault tolerance, and clear
reporting.

## 2. Goals and Objectives

### 2.1 Primary goals

1.  Build a centralized Android Host that coordinates multiple Android
    Workers.
2.  Use Bluetooth for Host--Worker communication so the coordination
    channel does not depend on the target router's Wi-Fi connection.
3.  Allow Workers to join while a session is already running.
4.  Automatically benchmark every newly joined Worker.
5.  Allocate simulator work according to measured device capacity.
6.  Display per-worker and combined processing rates.
7.  Update the Host dashboard every one second.
8.  Recover safely from worker disconnections.
9.  Stop all active simulator work when the Host issues a global stop.
10. Save session history and generate performance reports.

### 2.2 Non-goals and safety boundary

-   No automated password guessing against real Wi-Fi routers.
-   No WPA handshake capture, PMKID capture, or handshake cracking.
-   No attempts to bypass real network authentication.
-   No unauthorized network access or third-party testing.
-   Physical-router assessment, if included, is limited to authorized
    passive or configuration-oriented checks.

All distributed candidate processing and verification must use the
built-in local simulator and its synthetic test credentials.

## 3. System Overview

### 3.1 Device roles

**Host/Master** - One Android phone runs the central Host service. - The
user's Motorola Edge 2025 is the intended initial Host test device. -
The Host advertises a BLE service and accepts Worker connections. - It
owns the authoritative session state and task queue. - It benchmarks
Workers, schedules work, verifies simulator results, and controls
STOP/CONTINUE/PAUSE behavior.

**Worker** - Any supported Android phone can act as a Worker. - A Worker
scans for the WiFiGuard Host and connects as a BLE client. - It reports
device capabilities and completes a local benchmark. - It executes
assigned local simulator tasks. - It sends aggregated progress and
results to the Host. - It follows Host-issued session commands.

The practical number of simultaneous Workers is not fixed. It depends on
the Host's Bluetooth controller, Android implementation, connection
interval, BLE throughput, memory, and workload. It must be established
through real-device testing rather than promised in advance.

### 3.2 High-level architecture

``` text
                  WiFiGuard Host Phone
        +--------------------------------------+
        | Host UI / Dashboard                  |
        | Session Controller                   |
        | Worker Registry                      |
        | Benchmark Manager                    |
        | Adaptive Work Scheduler              |
        | Result Verifier                      |
        | Performance Monitor                  |
        | Session Database                     |
        | BLE GATT Server                      |
        +------------------+-------------------+
                           |
                    Bluetooth LE
             +-------------+-------------+
             |             |             |
        +----+----+   +----+----+   +----+----+
        | Worker 1|   | Worker 2|   | Worker N|
        | BLE     |   | BLE     |   | BLE     |
        | Client  |   | Client  |   | Client  |
        | Local   |   | Local   |   | Local   |
        | Simulator|  | Simulator|  | Simulator|
        +---------+   +---------+   +---------+
```

## 4. Technology Stack

  Layer                  Technology
  ---------------------- ----------------------------------------------------------
  Programming language   Kotlin
  UI                     Jetpack Compose
  Bluetooth discovery    Android BLE scanning
  Host communication     BLE GATT Server
  Worker communication   BLE GATT Client
  Background execution   Android Foreground Service
  Parallel processing    Kotlin Coroutines
  Local persistence      Room Database
  Preferences            DataStore
  Dependency injection   Hilt, optional
  Charts                 Compose-compatible chart library
  Testing                JUnit, Android instrumented tests, physical-device tests

### 4.1 Why BLE GATT

BLE GATT is the preferred transport because the Host can expose a GATT
service while Workers connect as GATT clients. It supports a structured
service-and-characteristic protocol and is suitable for low-volume
control and progress messages.

BLE is not intended to carry every simulator candidate or high-volume
computation data. Each Worker performs local computation and sends
compact progress aggregates and results.

BLE multi-connection capacity and throughput vary by device. The
implementation must test the actual Motorola Host and the selected
Worker phones.

## 5. Functional Requirements

### 5.1 Host requirements

-   Start and stop the BLE Host service.
-   Advertise the WiFiGuard service.
-   Discover and register Workers.
-   Approve or reject joining devices.
-   Automatically benchmark every newly joined Worker.
-   Display connected, benchmarking, idle, working, interrupted, and
    disconnected states.
-   Maintain the central task queue.
-   Assign simulator tasks according to measured capacity.
-   Accept progress updates and results.
-   Verify results against the local simulator.
-   Pause, continue, or stop the session.
-   Broadcast STOP_ALL to connected Workers.
-   Reconcile Worker state after reconnection.
-   Save session history and generate reports.

### 5.2 Worker requirements

-   Scan for available WiFiGuard Hosts.
-   Display the Host identity before joining.
-   Connect and authenticate.
-   Report device capabilities.
-   Run the benchmark when instructed.
-   Receive simulator tasks.
-   Execute local simulator work.
-   Send aggregated progress and task results.
-   Respond to heartbeat and control messages.
-   Stop promptly after STOP_ALL.
-   Reconnect and synchronize session state after a connection loss.

### 5.3 Dynamic joining

A Worker may join during an active session. The Host must:

1.  Register the Worker.
2.  Request capabilities.
3.  Run its automatic benchmark.
4.  Add its measured capacity to the scheduler.
5.  Assign pending, unstarted simulator work.
6.  Avoid duplicating completed work.
7.  Show the Worker in the live dashboard.

## 6. Benchmark and Worker Efficiency

### 6.1 Automatic benchmark

Every new Worker must be benchmarked automatically after registration.

The benchmark must use a harmless, fixed local computation workload. It
must not attempt real Wi-Fi authentication or interact with a physical
router's password interface.

Collect: - Benchmark score. - Measured simulator operations per
second. - Available CPU capacity. - Memory availability. - Battery
percentage and charging state. - Thermal status where Android exposes
it. - BLE round-trip latency. - Benchmark duration and timestamp.

### 6.2 Worker efficiency score

Calculate a normalized efficiency score from: - Benchmark performance. -
Actual simulator processing speed. - Bluetooth reliability. - Available
CPU capacity. - Battery condition. - Thermal condition.

Use this score as one input to workload scheduling. Do not treat it as a
permanent device rating. Recalculate or adjust it as device conditions
change.

### 6.3 Adaptive scheduling

The Host allocates pending work according to measured capacity.

Example only:

  Worker       Relative capacity   Illustrative allocation
  ---------- ------------------- -------------------------
  Worker A                   100                       50%
  Worker B                    60                       30%
  Worker C                    40                       20%

These values are illustrative, not fixed allocations. Actual allocations
must come from benchmark and runtime measurements.

Scheduling rules: - Assign pending tasks to available Workers. - Prefer
faster and healthier Workers. - Reduce allocations when a device becomes
hot or battery-constrained. - Rebalance unstarted work when a stronger
Worker joins. - Do not move or reassign completed work. - Use unique
task IDs and task leases to prevent duplicate completion. - Recover
interrupted tasks safely after a Worker disconnects. - Keep the Host
authoritative for task state.

## 7. Performance Monitoring

### 7.1 Dashboard refresh

The Host dashboard must refresh every **1 second**.

The refresh interval applies to UI presentation. It should not force
every Worker to transmit a BLE message every second. Workers should send
progress at an efficient configurable interval, with the Host updating
the display from the latest known values.

### 7.2 Required metrics

  -----------------------------------------------------------------------
  Metric                              Description
  ----------------------------------- -----------------------------------
  Per-worker simulator tests/sec      Measured local simulator rate for
                                      each Worker

  Combined simulator tests/sec        Sum of current Worker rates

  Completed tasks                     Tasks fully verified or completed

  Pending tasks                       Tasks not yet completed

  Active Workers                      Connected Workers participating in
                                      the session

  Benchmark score                     Latest benchmark result

  BLE latency                         Measured communication round-trip
                                      time

  CPU availability                    Available or estimated processing
                                      capacity

  Battery                             Battery percentage and charging
                                      state

  Thermal state                       Available Android thermal status

  Worker contribution                 Share of measured session work
  -----------------------------------------------------------------------

All rates and scores must be measured. Never display fabricated or
hardcoded performance figures.

### 7.3 Activity timeline

Add a live event timeline for: - Worker joined. - Worker approved or
rejected. - Benchmark started or completed. - Task assigned. - Task
progress received. - Worker disconnected or reconnected. - Task
recovered. - Session paused or resumed. - STOP_ALL issued. - Session
completed.

## 8. Bluetooth Networking Design

### 8.1 Connection lifecycle

1.  Host starts BLE advertising.
2.  Worker scans for the WiFiGuard service.
3.  Worker selects the Host and requests a connection.
4.  Host authenticates and registers the Worker.
5.  Host sends WELCOME.
6.  Worker reports CAPABILITIES.
7.  Host sends BENCHMARK_START.
8.  Worker returns BENCHMARK_RESULT.
9.  Host may assign simulator tasks.
10. Worker reports progress and results.
11. Worker and Host exchange heartbeat messages.
12. On disconnect, Host marks the Worker interrupted and recovers its
    unfinished task lease.

### 8.2 Connection management

-   Maintain a connection registry.
-   Limit concurrent GATT operations per connection.
-   Use connection priorities carefully.
-   Monitor connection failures and latency.
-   Avoid flooding BLE notifications.
-   Use compact payloads.
-   Support reconnect with session synchronization.
-   Test connection stability with increasing Worker counts.

### 8.3 Message delivery

Use acknowledgements for important control and task messages. Retry
messages when appropriate, using bounded retry counts and timeouts.
Message IDs and sequence numbers must make duplicate delivery safe.

## 9. Communication Protocol

### 9.1 Message envelope

Every application message should contain:

  Field         Purpose
  ------------- -----------------------------------------------
  `messageId`   Unique message identifier
  `sessionId`   Active session identifier
  `workerId`    Sender or target Worker identifier
  `type`        Message type
  `sequence`    Per-session or per-connection sequence number
  `payload`     Message-specific data
  `timestamp`   Message creation time

### 9.2 Message types

  -----------------------------------------------------------------------
  Message                 Direction               Purpose
  ----------------------- ----------------------- -----------------------
  `HELLO`                 Worker → Host           Request registration

  `WELCOME`               Host → Worker           Confirm registration

  `CAPABILITIES`          Worker → Host           Report device
                                                  capabilities

  `BENCHMARK_START`       Host → Worker           Start local benchmark

  `BENCHMARK_RESULT`      Worker → Host           Return benchmark data

  `ASSIGN_TASK`           Host → Worker           Assign simulator work

  `TASK_PROGRESS`         Worker → Host           Send aggregated
                                                  progress

  `TASK_RESULT`           Worker → Host           Return completed task
                                                  result

  `TASK_ACK`              Host → Worker           Acknowledge task result

  `HEARTBEAT`             Both                    Confirm connection
                                                  health

  `STOP_ALL`              Host → Workers          Stop active session
                                                  work

  `SESSION_STATE`         Host → Worker           Synchronize current
                                                  state

  `RESUME`                Host → Worker           Resume permitted work
                                                  after synchronization

  `PAUSE`                 Host → Workers          Pause local simulator
                                                  tasks

  `CONTINUE`              Host → Workers          Continue paused work
  -----------------------------------------------------------------------

### 9.3 Protocol reliability

-   Validate message schema and size.
-   Reject invalid session IDs.
-   Reject stale sequence numbers where appropriate.
-   Deduplicate messages by message ID.
-   Acknowledge important state changes.
-   Apply timeouts and bounded retries.
-   Record protocol errors for debugging.

## 10. Session and Task State Management

### 10.1 Task states

  State           Meaning
  --------------- ---------------------------------------
  `QUEUED`        Waiting for assignment
  `ASSIGNED`      Assigned to a Worker
  `RUNNING`       Worker is processing
  `COMPLETED`     Task completed and accepted
  `INTERRUPTED`   Worker disconnected before completion
  `CANCELLED`     Task cancelled by session control

### 10.2 Session states

Recommended states: - `IDLE` - `STARTING` - `RUNNING` - `PAUSING` -
`PAUSED` - `STOPPING` - `COMPLETED` - `FAILED`

### 10.3 Global STOP workflow

1.  Host changes session state to `STOPPING`.
2.  Host stops issuing new tasks.
3.  Host broadcasts `STOP_ALL`.
4.  Workers stop their local simulator tasks.
5.  Workers send stop acknowledgements.
6.  Host records final progress and results.
7.  Host marks remaining unfinished tasks as cancelled.
8.  Host marks the session `COMPLETED`.
9.  A reconnecting Worker receives the authoritative final session
    state.

The Host must handle Workers that do not acknowledge before the timeout.
Their status should be recorded as unconfirmed rather than falsely
reported as stopped.

### 10.4 Disconnect and recovery

-   Detect missed heartbeats.
-   Mark the Worker disconnected or interrupted.
-   Expire or revoke its task lease.
-   Requeue unfinished work after confirming it was not completed.
-   Preserve completed work.
-   On reconnection, authenticate the Worker again.
-   Send the latest `SESSION_STATE`.
-   Resume only tasks that the Host explicitly reassigns.

## 11. Security Architecture

### 11.1 Device admission

-   Require Host approval for unknown Workers.
-   Show a recognizable Host name and session identity.
-   Use a session PIN or QR-based joining option.
-   Issue short-lived or session-scoped application tokens.
-   Allow the Host to remove a Worker.

### 11.2 Message protection

-   Use authenticated pairing where supported.
-   Apply application-level encryption and message authentication.
-   Protect session tokens and avoid writing secrets to logs.
-   Use unique message IDs and sequence numbers.
-   Reject replayed, malformed, or unauthorized messages.
-   Validate task ownership and session membership.

### 11.3 Data protection

-   Store only necessary session and device data.
-   Keep credentials and tokens out of exported reports.
-   Provide a way to delete session history.
-   Avoid collecting unrelated personal information from Worker phones.

## 12. Application UI

### 12.1 Host mode

Main screens: 1. Host dashboard. 2. Worker management. 3. Active
session. 4. Performance analytics. 5. Session history. 6. Settings.

Dashboard components: - Start/stop Host service. - Active session
status. - Connected Worker count. - Worker list with live status. -
Per-worker and combined simulator rate. - Completed and pending task
counts. - Benchmark score. - BLE latency. - Battery and thermal
indicators. - Pause, Continue, and Stop All controls. - Activity
timeline.

### 12.2 Worker mode

Main screens: 1. Find Host. 2. Host details and join approval. 3.
Connection status. 4. Benchmark status. 5. Assigned simulator task. 6.
Local progress. 7. Battery and thermal status. 8. Disconnect control.

### 12.3 Visual direction

Use a clean dark cybersecurity-inspired interface. Prioritize readable
metrics, clear connection states, accessible contrast, and simple
controls. Avoid unnecessary visual effects that make live data harder to
read.

## 13. Database Design

Use Room for local persistence.

Suggested entities:

### `WorkerEntity`

-   `workerId`
-   `displayName`
-   `deviceModel`
-   `connectionState`
-   `benchmarkScore`
-   `lastMeasuredRate`
-   `batteryPercent`
-   `thermalStatus`
-   `lastSeenAt`

### `SessionEntity`

-   `sessionId`
-   `createdAt`
-   `startedAt`
-   `endedAt`
-   `sessionState`
-   `simulatorConfiguration`
-   `totalCompletedTasks`
-   `totalCancelledTasks`

### `TaskEntity`

-   `taskId`
-   `sessionId`
-   `workerId`
-   `taskState`
-   `leaseExpiresAt`
-   `progress`
-   `createdAt`
-   `updatedAt`

### `SessionEventEntity`

-   `eventId`
-   `sessionId`
-   `workerId`
-   `eventType`
-   `details`
-   `timestamp`

Do not store real Wi-Fi passwords or third-party network credentials.

## 14. Suggested Project Structure

``` text
WiFiGuard/
├── app/
│   ├── ui/
│   │   ├── dashboard/
│   │   ├── workers/
│   │   ├── sessions/
│   │   ├── performance/
│   │   ├── reports/
│   │   └── settings/
│   ├── bluetooth/
│   │   ├── BleHostServer.kt
│   │   ├── BleWorkerClient.kt
│   │   ├── ConnectionManager.kt
│   │   ├── GattServiceDefinition.kt
│   │   └── MessageProtocol.kt
│   ├── engine/
│   │   ├── SessionManager.kt
│   │   ├── WorkScheduler.kt
│   │   ├── WorkerRegistry.kt
│   │   ├── BenchmarkEngine.kt
│   │   ├── WorkerEfficiency.kt
│   │   ├── PerformanceMonitor.kt
│   │   └── ResultVerifier.kt
│   ├── simulator/
│   │   ├── RouterEmulator.kt
│   │   ├── SimulatorTask.kt
│   │   └── TestCredential.kt
│   ├── database/
│   │   ├── AppDatabase.kt
│   │   ├── WorkerEntity.kt
│   │   ├── SessionEntity.kt
│   │   ├── TaskEntity.kt
│   │   └── SessionEventEntity.kt
│   ├── service/
│   │   ├── HostForegroundService.kt
│   │   └── WorkerForegroundService.kt
│   └── WiFiGuardApplication.kt
├── docs/
│   ├── architecture.md
│   ├── protocol.md
│   └── test-plan.md
└── README.md
```

## 15. Development Roadmap

### Phase 1 --- Android foundation

-   Create Kotlin Android project.
-   Add Jetpack Compose navigation.
-   Implement Host and Worker modes.
-   Configure Bluetooth permissions for supported Android versions.
-   Add basic local storage.

### Phase 2 --- BLE communication

-   Implement Host GATT server.
-   Implement Worker GATT client.
-   Add service discovery and registration.
-   Exchange HELLO and WELCOME.
-   Test one Worker.

### Phase 3 --- Multiple Workers

-   Support multiple concurrent Worker connections.
-   Add connection registry.
-   Add Worker approval and removal.
-   Test dynamic joining during an active session.

### Phase 4 --- Benchmark engine

-   Implement harmless local benchmark.
-   Automatically benchmark each new Worker.
-   Record benchmark, CPU, memory, battery, thermal, and latency
    information.
-   Calculate the Worker efficiency score.

### Phase 5 --- Simulator and scheduler

-   Build the local router-authentication simulator with synthetic test
    credentials.
-   Implement simulator task generation and local verification.
-   Add capacity-based scheduling.
-   Add task IDs, leases, acknowledgements, and duplicate protection.

### Phase 6 --- Performance dashboard

-   Show per-worker and combined simulator tests/sec.
-   Show completed and pending work.
-   Show latency, benchmark score, battery, CPU, and thermal
    information.
-   Refresh the UI every one second.
-   Add an activity timeline.

### Phase 7 --- Reliability

-   Implement heartbeat monitoring.
-   Add reconnect and session synchronization.
-   Recover interrupted tasks.
-   Implement PAUSE, CONTINUE, and STOP_ALL.
-   Test missing acknowledgements and partial disconnections.

### Phase 8 --- Reports and polish

-   Add session history.
-   Generate PDF reports.
-   Export CSV metrics.
-   Improve accessibility and error messages.
-   Run multi-device stress tests.

## 16. First Prototype Milestone

Build a small working prototype before implementing the full
application.

1.  Motorola Edge 2025 starts the BLE Host.
2.  One Android phone connects as Worker 1.
3.  A second phone joins while the Host remains active.
4.  Host displays both Workers.
5.  Each Worker is automatically benchmarked.
6.  Host assigns a harmless local simulator task.
7.  Both Workers execute their local tasks.
8.  Workers send aggregated progress and results.
9.  Host displays per-worker and combined processing rates.
10. Host sends STOP_ALL.
11. Both Workers stop and acknowledge.

After this milestone works reliably, add dynamic scheduling, database
persistence, recovery, and reporting.

## 17. Testing and Acceptance Criteria

### 17.1 Functional acceptance

-   Host starts and advertises its BLE service.
-   Workers can discover and connect to the Host.
-   Multiple Workers can register.
-   A Worker can join during an active session.
-   Every new Worker is automatically benchmarked.
-   Tasks are assigned according to measured capacity.
-   Workers execute only local simulator tasks.
-   Host displays measured per-worker and combined tests/sec.
-   Dashboard refreshes every one second.
-   Worker disconnections are detected.
-   Interrupted work is safely recovered.
-   Completed work is not duplicated.
-   Host verifies simulator results.
-   STOP_ALL stops connected Workers.
-   Reconnected Workers synchronize session state.
-   Session history is saved.

### 17.2 Performance tests

Test progressively with 2, 4, 6, 8, and 10 Workers where hardware
permits. These are test milestones, not guaranteed connection limits.

Measure: - Successful connection rate. - Connection stability. - BLE
latency. - Message delivery and retry rate. - Aggregate simulator
throughput. - Host CPU and memory use. - Worker battery and thermal
behavior. - Dashboard update consistency.

### 17.3 Fault-injection tests

-   Disconnect one Worker during a task.
-   Reconnect a Worker after its task lease expires.
-   Send a duplicate task result.
-   Delay or drop an acknowledgement.
-   Stop a Worker application unexpectedly.
-   Issue STOP_ALL during active processing.
-   Restart the Host and inspect saved session state.

## 18. Risks and Mitigations

  -----------------------------------------------------------------------
  Risk                                Mitigation
  ----------------------------------- -----------------------------------
  BLE connection limits vary by       Test actual hardware and scale
  device                              gradually

  BLE throughput is limited           Send compact aggregated updates

  GATT operations conflict            Serialize or coordinate operations
                                      per connection

  Worker disconnects                  Use task leases and safe recovery

  Duplicate messages                  Use message IDs and idempotent
                                      handling

  Worker overheats                    Apply thermal-aware scheduling

  Worker battery drains               Apply battery-aware scheduling

  Host becomes overloaded             Monitor Host resources and limit
                                      active work

  Android background restrictions     Use a properly declared foreground
                                      service and test lifecycle behavior

  Misleading performance metrics      Calculate rates from measured
                                      simulator work only
  -----------------------------------------------------------------------

## 19. Future Enhancements

Potential future additions: - More advanced scheduler strategies. -
Worker reliability history. - Configurable benchmark profiles. - Local
network inventory and authorized configuration audit modules. - QR-based
Host discovery. - Optional local-only report sharing. - More detailed
performance graphs. - Host backup and session export/import.

Any physical-router assessment module must remain separate from the
simulator's candidate-processing workflow and must not perform automated
password guessing.

## 20. Final Project Definition

WiFiGuard is a centralized Bluetooth-based Android system that
distributes controlled local security-simulation workloads across
multiple mobile devices. It automatically benchmarks new Workers,
dynamically allocates pending work, monitors performance, handles
disconnections, verifies simulator results, and provides centralized
session control and reporting.

Its core contribution is a practical, measurable, fault-tolerant
multi-device coordination architecture using BLE, adaptive scheduling,
and a controlled local Wi-Fi authentication simulator.

**Finalized core settings** - One Host/Master phone. - Multiple
dynamically joining Android Workers. - BLE GATT communication. -
Automatic benchmark for every new Worker. - Adaptive workload
distribution. - Dashboard refresh every 1 second. - Per-worker and
combined simulator tests/sec. - Battery- and thermal-aware scheduling. -
Fault-tolerant task recovery. - Centralized STOP_ALL. - Session history
and performance reports. - Local simulator only for credential-candidate
testing.
