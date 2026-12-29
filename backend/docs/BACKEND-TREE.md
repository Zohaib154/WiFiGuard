# WiFiGuard Backend Tree

## Safety boundary (non-negotiable)

- Candidate verification runs ONLY against the built-in local simulator
  with synthetic test credentials, or against the owner's own ESP lab
  access point in an isolated lab session.
- No automated password guessing against real/third-party routers.
- No handshake/PMKID capture or cracking. No real Wi-Fi passwords stored.
- ESP lab mode requires an explicit lab-session confirmation flag and a
  lab SSID prefix (`WiFiGuard-Lab-`); anything else is refused in code.

## Tree

```text
WiFiGuard
├── Host (one phone, authoritative)
│   ├── SessionManager        session lifecycle, STOP_ALL, pause/continue
│   ├── WorkerRegistry        join approval, heartbeat, disconnect recovery
│   ├── WorkScheduler         capacity-weighted task ranges, leases, dedupe
│   ├── BenchmarkEngine       harmless local benchmark, efficiency score
│   ├── RouterSimulator       synthetic credential check + lockout model
│   ├── LockoutDetector       detect lockout, auto-wait, then continue
│   ├── BleHostServer         BLE GATT server + advertising
│   ├── HostForegroundService background survival
│   ├── SessionStore          local file persistence (no real passwords)
│   └── ReportGenerator       CSV/JSON report, security score, fixes
├── Worker (many phones + laptop later)
│   ├── BleWorkerClient       scan, connect, GATT client
│   ├── BenchmarkEngine       same harmless local benchmark
│   ├── RouterSimulator       local simulator task execution
│   └── WorkerForegroundService
├── Shared
│   ├── core/Core.java        states, message types, data classes (contract)
│   ├── protocol/MessageProtocol.java  envelope, sequence, dedupe, ACK
│   └── protocol/Chunking.java         BLE MTU chunking + reassembly
└── Bridge
    └── bridge/BackendBridge.java  WebView JS interface for the frontend
```

## Flow

```text
Host start
  -> BLE advertise -> Worker HELLO -> Host approve (PIN/QR later)
  -> CAPABILITIES -> BENCHMARK_START -> BENCHMARK_RESULT
  -> scheduler splits simulator range by measured capacity
  -> ASSIGN_TASK (lease) -> TASK_PROGRESS -> TASK_RESULT -> TASK_ACK
  -> heartbeat watch -> disconnect = lease expire + requeue unfinished
  -> lockout detected (simulator/ESP lab) -> auto-wait -> continue
  -> PAUSE / CONTINUE / STOP_ALL -> final state -> report saved
```

## Module ownership (one issue = one API model, isolated files)

| File | Model |
|---|---|
| simulator/RouterSimulator.java (+LockoutDetector) | NVIDIA-155 GLM (CanTrust all keys HTTP 500) |
| engine/WorkScheduler.java | NVIDIA GLM |
| protocol/MessageProtocol.java + Chunking.java | NVIDIA (Tech) GLM |
| engine/SessionManager.java + WorkerRegistry.java | NVIDIA GLM (AnyAPI 429/model errors) |
| engine/BenchmarkEngine.java + report/ReportGenerator.java | Cloudflare Llama |
| ble/BleHostServer.java + BleWorkerClient.java | NVIDIA-Tech GLM (xKiro permission denied) |
| core/Core.java, bridge, services, storage, integration | Muse (integrator) |

## Rules

- Pure Java, no external dependencies (manual aapt2/javac/d8 build).
- Dashboard refresh 1s in UI; BLE progress aggregated, not per-second flood.
- Every rate measured, never fabricated.
- Duplicate results safe: task IDs + leases + message sequence/dedupe.
- Laptop portable exe later: same protocol, worker role only.

## Status 2026-12-29

- Backend integrated into frontend-app, WebView bridge `WiFiGuardBackend`.
- Compile pass (36 classes), 21/21 JVM tests pass (simulator, lockout auto-wait,
  ESP-lab guard, scheduler leases/dedupe, protocol, chunking, benchmark, report).
- APK `frontend-app/build/WiFiGuard-backend.apk` 111 KB, signature verified.
- Not yet proven: real BLE Host/Worker on phones, ESP lab session, laptop exe.
- Integrator fixes: ReportGenerator missing ArrayList import; candidateForIndex
  digit order (model redo timed out).
