package com.zohaib.wifiguard.backend.bridge;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.StatFs;
import android.webkit.JavascriptInterface;
import com.zohaib.wifiguard.backend.ble.BleHostServer;
import com.zohaib.wifiguard.backend.ble.BleWorkerClient;
import com.zohaib.wifiguard.backend.core.Core;
import com.zohaib.wifiguard.backend.engine.BenchmarkEngine;
import com.zohaib.wifiguard.backend.engine.SessionManager;
import com.zohaib.wifiguard.backend.engine.WorkScheduler;
import com.zohaib.wifiguard.backend.engine.WorkerRegistry;
import com.zohaib.wifiguard.backend.protocol.Chunking;
import com.zohaib.wifiguard.backend.protocol.MessageProtocol;
import com.zohaib.wifiguard.backend.report.ReportGenerator;
import com.zohaib.wifiguard.backend.service.HostForegroundService;
import com.zohaib.wifiguard.backend.service.WorkerForegroundService;
import com.zohaib.wifiguard.backend.simulator.RouterSimulator;
import com.zohaib.wifiguard.backend.storage.SessionStore;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Real standalone backend for WiFiGuard. No sample data anywhere:
 * device/battery/Wi-Fi/Bluetooth values are read from Android, workers are
 * real BLE connections, simulator progress is measured live.
 * Safety: synthetic simulator credential only; ESP lab network is picked
 * from the real scan list with explicit owner confirmation (random SSID ok).
 */
public class BackendBridge {
    private final Activity activity;
    private final Context ctx;
    private final WorkerRegistry registry = new WorkerRegistry();
    private final Map<String, Core.WorkerInfo> pending = new HashMap<>();
    private final Map<String, Chunking.Reassembler> hostRx = new HashMap<>();
    private final Chunking.Reassembler workerRx = new Chunking.Reassembler();
    private final List<String> activityLog = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicLong seq = new AtomicLong(1);
    private BleHostServer host;
    private BleWorkerClient workerClient;
    private volatile boolean hostRunning = false;
    private volatile boolean workerConnected = false;
    private volatile boolean workerScanning = false;
    // This phone's own role when it joins another phone as a worker.
    private volatile boolean workerApproved = false;
    private volatile boolean workerWorking = false;
    private volatile boolean workerPausedByHost = false;
    private volatile String workerHostName = "";
    private volatile String workerTaskId = "";
    private volatile long workerTaskStart = 0, workerTaskEnd = 0, workerTaskChecked = 0;
    private volatile long workerTotalChecked = 0;
    private volatile String workerLastEvent = "";
    private SessionManager session;
    private WorkScheduler scheduler;
    private Thread sessionThread;
    private final AtomicBoolean stopFlag = new AtomicBoolean(false);
    private volatile boolean paused = false;
    private volatile long checked = 0, lockouts = 0, foundIndex = -1, sessionStartMs = 0, sessionEndMs = 0;
    private volatile boolean found = false;
    private volatile int sessionDigits = 0;
    private volatile String lastError = "";
    private volatile String wifiScanJson = "[]";
    private volatile long wifiScanAt = 0;
    private final java.util.Set<String> lastScanKeys = Collections.synchronizedSet(new java.util.HashSet<String>());
    private volatile String selectedEspSsid = "", selectedEspBssid = "";
    private volatile boolean selectedEspOwnerConfirmed = false;
    private volatile long selectedEspAt = 0;
    private volatile double localBenchmark = 0, localRate = 0;
    private String syntheticHash = "";
    private volatile java.util.List<String> wordList = null;
    private volatile String foundCandidate = "";
    private volatile String sessionMode = ""; // "wordlist" | "numeric" | ""
    private final MessageProtocol.Deduper hostDeduper = new MessageProtocol.Deduper();
    private final MessageProtocol.Deduper workerDeduper = new MessageProtocol.Deduper();
    private volatile String selectedEspCapabilities = "";
    private final Map<String, String> scanCapabilities = Collections.synchronizedMap(new HashMap<String, String>());

    public BackendBridge(Activity activity) {
        this.activity = activity;
        this.ctx = activity.getApplicationContext();
        log("App started on " + Build.MANUFACTURER + " " + Build.MODEL);
    }

    private void log(String s) {
        synchronized (activityLog) {
            activityLog.add(System.currentTimeMillis() + "|" + s);
            while (activityLog.size() > 100) activityLog.remove(0);
        }
    }
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }
    private boolean hasPerm(String p) {
        return Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @JavascriptInterface public void requestPermissions() {
        final String[] perms = Build.VERSION.SDK_INT >= 31
            ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        activity.runOnUiThread(() -> activity.requestPermissions(perms, 42));
    }

    // ---------- real device / status ----------
    @JavascriptInterface public String getStatusJson() {
        try { return buildStatus(); } catch (Exception e) { return "{\"error\":\"" + esc(String.valueOf(e)) + "\"}"; }
    }
    private String buildStatus() {
        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        int battery = bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
        Intent bi = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        boolean charging = false;
        if (bi != null) { int st = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL; }
        String thermal = "unknown";
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) thermal = String.valueOf(pm.getCurrentThermalStatus());
        }
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        StatFs fs = new StatFs(ctx.getFilesDir().getAbsolutePath());
        BluetoothManager btm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = btm != null ? btm.getAdapter() : null;
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        String ssid = "";
        try { if (wm != null) { WifiInfo wi = wm.getConnectionInfo(); if (wi != null) ssid = wi.getSSID(); } } catch (Exception ignored) {}
        if (ssid != null && ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\""))
            ssid = ssid.substring(1, ssid.length() - 1);
        if ("<unknown ssid>".equals(ssid)) ssid = "";
        Core.SessionInfo s = session == null ? null : session.info();
        long total = s == null ? 0 : s.totalCandidates;
        long displayChecked = checked;
        for (Core.WorkerInfo w : registry.all())
            if (w.state == Core.WorkerState.WORKING) displayChecked += w.currentTaskChecked;
        if (total > 0 && displayChecked > total) displayChecked = total;
        double elapsed = sessionStartMs == 0 ? 0 : ((sessionEndMs > 0 ? sessionEndMs : System.currentTimeMillis()) - sessionStartMs) / 1000.0;
        double rate = elapsed > 0.2 ? displayChecked / elapsed : 0;
        double eta = (!paused && rate > 0 && total > displayChecked) ? (total - displayChecked) / rate : -1;
        StringBuilder j = new StringBuilder();
        j.append("{\"device\":{");
        j.append("\"model\":\"").append(esc(Build.MANUFACTURER + " " + Build.MODEL)).append("\",");
        j.append("\"android\":\"").append(esc(Build.VERSION.RELEASE)).append("\",\"sdk\":").append(Build.VERSION.SDK_INT).append(",");
        j.append("\"battery\":").append(battery).append(",\"charging\":").append(charging).append(",");
        j.append("\"thermal\":\"").append(esc(thermal)).append("\",");
        j.append("\"ramFreeMb\":").append(mi.availMem / 1048576).append(",\"ramTotalMb\":").append(mi.totalMem / 1048576).append(",");
        j.append("\"storageFreeMb\":").append(fs.getAvailableBytes() / 1048576).append("},");
        j.append("\"bluetoothOn\":").append(adapter != null && adapter.isEnabled()).append(",");
        j.append("\"wifiOn\":").append(wm != null && wm.isWifiEnabled()).append(",");
        j.append("\"currentSsid\":\"").append(esc(ssid)).append("\",");
        j.append("\"hostRunning\":").append(hostRunning).append(",\"workerConnected\":").append(workerConnected)
         .append(",\"workerScanning\":").append(workerScanning).append(",");
        String role = hostRunning ? "host" : workerConnected ? "worker" : workerScanning ? "worker-searching" : "idle";
        j.append("\"role\":\"").append(role).append("\",\"worker\":{")
         .append("\"approved\":").append(workerApproved)
         .append(",\"working\":").append(workerWorking)
         .append(",\"pausedByHost\":").append(workerPausedByHost)
         .append(",\"hostName\":\"").append(esc(workerHostName)).append("\"")
         .append(",\"taskId\":\"").append(esc(workerTaskId)).append("\"")
         .append(",\"taskStart\":").append(workerTaskStart)
         .append(",\"taskEnd\":").append(workerTaskEnd)
         .append(",\"taskChecked\":").append(workerTaskChecked)
         .append(",\"totalChecked\":").append(workerTotalChecked)
         .append(",\"lastEvent\":\"").append(esc(workerLastEvent)).append("\"},");
        j.append("\"localBenchmark\":").append(localBenchmark).append(",\"localRate\":").append(localRate).append(",");
        j.append("\"lastError\":\"").append(esc(lastError)).append("\",");
        j.append("\"permissions\":{");
        j.append("\"bleScan\":").append(hasPerm(Manifest.permission.BLUETOOTH_SCAN)).append(",");
        j.append("\"bleConnect\":").append(hasPerm(Manifest.permission.BLUETOOTH_CONNECT)).append(",");
        j.append("\"bleAdvertise\":").append(hasPerm(Manifest.permission.BLUETOOTH_ADVERTISE)).append(",");
        j.append("\"location\":").append(hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)).append("},");
        j.append("\"session\":{");
        j.append("\"id\":\"").append(s == null ? "" : esc(s.sessionId)).append("\",");
        j.append("\"state\":\"").append(s == null ? "IDLE" : s.state.name()).append("\",");
        j.append("\"mode\":\"").append(s == null ? "" : s.mode.name()).append("\",");
        j.append("\"sessionMode\":\"").append(sessionMode).append("\",")
         .append("\"totalWords\":").append("wordlist".equals(sessionMode) ? total : 0).append(",")
         .append("\"foundCandidate\":\"").append(esc(foundCandidate)).append("\",")
         .append("\"digits\":").append(sessionDigits).append(",\"total\":").append(total)
         .append(",\"checked\":").append(displayChecked).append(",\"found\":").append(found)
         .append(",\"foundIndex\":").append(foundIndex).append(",\"lockouts\":").append(lockouts)
         .append(",\"elapsedSec\":").append(elapsed).append(",\"ratePerSec\":").append(rate)
         .append(",\"etaSec\":").append(eta)
         .append(",\"tasksDone\":").append(scheduler == null ? 0 : scheduler.completedTasks())
         .append(",\"tasksPending\":").append(scheduler == null ? 0 : scheduler.pendingTasks())
         .append("},");
        j.append("\"pending\":[");
        synchronized (pending) {
            int i = 0;
            for (Core.WorkerInfo w : pending.values()) { if (i++ > 0) j.append(","); j.append(workerJson(w)); }
        }
        j.append("],\"workers\":[");
        List<Core.WorkerInfo> ws = registry.all();
        for (int i = 0; i < ws.size(); i++) { if (i > 0) j.append(","); j.append(workerJson(ws.get(i))); }
        j.append("],\"wifiScan\":").append(wifiScanJson).append(",\"wifiScanAt\":").append(wifiScanAt).append(",");
        j.append("\"selectedEsp\":{\"ssid\":\"").append(esc(selectedEspSsid)).append("\",\"bssid\":\"")
         .append(esc(selectedEspBssid)).append("\",\"capabilities\":\"").append(esc(selectedEspCapabilities))
         .append("\",\"ownerConfirmed\":").append(selectedEspOwnerConfirmed)
         .append(",\"selectedAt\":").append(selectedEspAt).append("},");
        j.append("\"activity\":[");
        synchronized (activityLog) {
            for (int i = 0; i < activityLog.size(); i++) { if (i > 0) j.append(",");
                j.append("\"").append(esc(activityLog.get(i))).append("\""); }
        }
        j.append("]}");
        return j.toString();
    }
    private String workerJson(Core.WorkerInfo w) {
        return "{\"id\":\"" + esc(w.workerId) + "\",\"name\":\"" + esc(w.displayName)
            + "\",\"model\":\"" + esc(w.deviceModel) + "\",\"state\":\"" + w.state.name()
            + "\",\"benchmark\":" + w.benchmarkOpsPerSec + ",\"rate\":" + w.lastRatePerSec
            + ",\"battery\":" + w.batteryPercent + ",\"charging\":" + w.charging
            + ",\"thermal\":\"" + esc(w.thermalStatus) + "\",\"latencyMs\":" + w.bleLatencyMs
            + ",\"completed\":" + w.completedCandidates
            + ",\"currentChecked\":" + w.currentTaskChecked
            + ",\"lastSeenMs\":" + w.lastSeenAtMs + "}";
    }

    // ---------- Wi-Fi scan (real) ----------
    @JavascriptInterface public String scanWifi() {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "{\"error\":\"Wi-Fi service unavailable\"}";
            if (!wm.isWifiEnabled()) { lastError = "Wi-Fi is off"; return "{\"error\":\"Wi-Fi is off\"}"; }
            boolean started = false;
            try { started = wm.startScan(); } catch (Exception ignored) {}
            List<ScanResult> results = null;
            try { results = wm.getScanResults(); } catch (SecurityException e) {
                lastError = "Location permission needed for Wi-Fi scan"; requestPermissions();
                return "{\"error\":\"" + esc(lastError) + "\"}";
            }
            if (results != null) Collections.sort(results, (a, b) -> Integer.compare(b.level, a.level));
            // Keep the previous list if this scan came back empty (Android
            // scan throttling), otherwise the shown networks vanish and
            // selection against the last list fails.
            if (results == null || results.isEmpty()) {
                if (wifiScanAt > 0) {
                    lastError = "Scan throttled by Android, purani list hi dikhai ja rahi hai. Thodi der baad dobara scan karo.";
                    return "{\"ok\":true,\"count\":-1,\"scanStarted\":" + started + ",\"keptPrevious\":true}";
                }
            }
            synchronized (lastScanKeys) { lastScanKeys.clear(); }
            StringBuilder j = new StringBuilder("[");
            int n = 0;
            if (results != null) for (ScanResult r : results) {
                if (n++ > 0) j.append(",");
                String ssid = Build.VERSION.SDK_INT >= 33 && r.getWifiSsid() != null
                    ? String.valueOf(r.getWifiSsid()) : r.SSID;
                if (ssid != null && ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\""))
                    ssid = ssid.substring(1, ssid.length() - 1);
                j.append("{\"ssid\":\"").append(esc(ssid)).append("\",\"bssid\":\"").append(esc(r.BSSID))
                 .append("\",\"signalDbm\":").append(r.level).append(",\"frequencyMhz\":").append(r.frequency)
                 .append(",\"capabilities\":\"").append(esc(r.capabilities)).append("\"")
                 .append(",\"isLab\":").append(ssid != null && ssid.startsWith("WiFiGuard-Lab-"))
                 .append(",\"selected\":").append(selectedEspOwnerConfirmed && r.BSSID != null
                     && r.BSSID.equalsIgnoreCase(selectedEspBssid)).append("}");
                if (r.BSSID != null) {
                    lastScanKeys.add((ssid == null ? "" : ssid) + "|" + r.BSSID.toLowerCase());
                    scanCapabilities.put(r.BSSID.toLowerCase(), r.capabilities == null ? "" : r.capabilities);
                }
            }
            j.append("]");
            wifiScanJson = j.toString(); wifiScanAt = System.currentTimeMillis();
            if (n == 0) {
                boolean locOn = true;
                try { android.location.LocationManager lm = (android.location.LocationManager)
                    ctx.getSystemService(Context.LOCATION_SERVICE);
                    locOn = lm == null || lm.isLocationEnabled(); } catch (Exception ignored) {}
                lastError = locOn ? "No networks in scan yet. Scan dobara karo, ESP on rakho."
                    : "Phone Location ON karo, phir Scan Wi-Fi karo.";
            } else if (lastError.startsWith("No networks") || lastError.startsWith("Phone Location")) lastError = "";
            log("Wi-Fi scan: " + n + " networks" + (started ? "" : " (cached results)"));
            return "{\"ok\":true,\"count\":" + n + ",\"scanStarted\":" + started + "}";
        } catch (Exception e) { lastError = String.valueOf(e); return "{\"error\":\"" + esc(lastError) + "\"}"; }
    }

    // ---------- Host / Worker BLE ----------
    @JavascriptInterface public synchronized String startHost() {
        if (hostRunning) return "{\"ok\":true,\"already\":true}";
        if (workerConnected || workerScanning)
            return "{\"error\":\"Ye phone Worker hai. Pehle Disconnect from Host karo, phir Host start karo\"}";
        if (!hasPerm(Manifest.permission.BLUETOOTH_CONNECT) || !hasPerm(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            requestPermissions(); lastError = "Bluetooth permission needed"; return "{\"error\":\"" + lastError + "\"}";
        }
        host = new BleHostServer(ctx, new BleHostServer.Listener() {
            public void onWorkerConnected(String addr) {
                Core.WorkerInfo w = new Core.WorkerInfo(addr, "Joining device", "unknown");
                synchronized (pending) { pending.put(addr, w); }
                log("Worker wants to join: " + addr);
            }
            public void onWorkerDisconnected(String addr) {
                synchronized (pending) { pending.remove(addr); }
                registry.setState(addr, Core.WorkerState.DISCONNECTED);
                Core.WorkerInfo w = registry.get(addr);
                if (w != null) w.currentTaskChecked = 0;
                if (scheduler != null) {
                    int rq = scheduler.requeueWorker(addr);
                    if (rq > 0) log("Worker disconnected, " + rq + " task(s) requeued: " + addr);
                }
                log("Worker disconnected: " + addr);
            }
            public void onWorkerMessage(String addr, byte[] data) { onHostMessage(addr, data); }
        });
        hostRunning = host.start();
        if (hostRunning) {
            try { ctx.startForegroundService(new Intent(ctx, HostForegroundService.class)); } catch (Exception ignored) {}
            log("Host started, advertising over BLE");
            return "{\"ok\":true}";
        }
        lastError = "Host failed to start. Bluetooth on hai?";
        return "{\"error\":\"" + esc(lastError) + "\"}";
    }
    @JavascriptInterface public synchronized String stopHost() {
        if (host != null) {
            for (Core.WorkerInfo w : registry.all())
                sendToWorker(w.workerId, Core.MessageType.STOP_ALL, "host-stopped");
            host.stop();
        }
        hostRunning = false;
        synchronized (pending) { pending.clear(); }
        for (Core.WorkerInfo w : registry.all()) {
            registry.setState(w.workerId, Core.WorkerState.DISCONNECTED);
            Core.WorkerInfo live = registry.get(w.workerId);
            if (live != null) live.currentTaskChecked = 0;
        }
        if (scheduler != null) scheduler.requeueExpired(System.currentTimeMillis() + 86400000L);
        try { ctx.stopService(new Intent(ctx, HostForegroundService.class)); } catch (Exception ignored) {}
        log("Host stopped");
        return "{\"ok\":true}";
    }
    @JavascriptInterface public String approveWorker(String id) {
        Core.WorkerInfo w;
        synchronized (pending) { w = pending.remove(id); }
        if (w == null) return "{\"error\":\"No pending worker\"}";
        w.state = Core.WorkerState.IDLE;
        registry.add(w);
        sendToWorker(id, Core.MessageType.WELCOME, "approved|" + Build.MANUFACTURER + " " + Build.MODEL);
        log("Worker approved: " + w.displayName);
        assignNextToWorker(id);
        return "{\"ok\":true}";
    }
    @JavascriptInterface public String rejectWorker(String id) {
        synchronized (pending) { pending.remove(id); }
        sendToWorker(id, Core.MessageType.STOP_ALL, "rejected");
        if (host != null) host.disconnect(id);
        log("Worker rejected: " + id);
        return "{\"ok\":true}";
    }
    @JavascriptInterface public String removeWorker(String id) {
        if (scheduler != null) scheduler.requeueWorker(id);
        registry.remove(id);
        if (host != null) host.disconnect(id);
        log("Worker removed: " + id); return "{\"ok\":true}";
    }
    @JavascriptInterface public synchronized String findHost() {
        if (hostRunning)
            return "{\"error\":\"Ye phone Host hai. Pehle Stop Host karo, phir Find Host karo\"}";
        if (workerConnected) return "{\"ok\":true,\"already\":true}";
        if (!hasPerm(Manifest.permission.BLUETOOTH_SCAN) || !hasPerm(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestPermissions(); return "{\"error\":\"Bluetooth permission needed\"}";
        }
        if (workerClient == null) workerClient = new BleWorkerClient(ctx, new BleWorkerClient.Listener() {
            public void onConnected() {
                workerConnected = true; workerScanning = false;
                workerApproved = false; workerWorking = false; workerPausedByHost = false;
                workerLastEvent = "Connected to Host, approval ka wait hai";
                log("Connected to Host, sending HELLO");
                new Thread(() -> {
                    BenchmarkEngine.Result b = BenchmarkEngine.run(800);
                    localBenchmark = b.opsPerSec;
                    BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                    int bat = bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
                    sendToHost(Core.MessageType.HELLO, Build.MODEL + "|" + Build.MANUFACTURER + " " + Build.MODEL
                        + "|" + bat + "|" + b.opsPerSec);
                }).start();
                new Thread(() -> {
                    while (workerConnected) {
                        sleep(10000);
                        if (!workerConnected) break;
                        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                        int bat = bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
                        sendToHost(Core.MessageType.HEARTBEAT, String.valueOf(bat));
                    }
                }).start();
            }
            public void onDisconnected() {
                workerConnected = false; workerScanning = false;
                workerApproved = false; workerWorking = false; workerPausedByHost = false;
                workerLastEvent = "Host se disconnect ho gaya";
                log("Disconnected from Host");
            }
            public void onScanTimeout() {
                workerConnected = false; workerScanning = false;
                workerLastEvent = "Host nahi mila (30s). Host phone par Start Host karke dobara Find Host karo";
                log("Host scan timed out");
            }
            public void onMessage(byte[] data) { onWorkerMessage(data); }
        });
        workerApproved = false; workerWorking = false; workerHostName = "";
        workerLastEvent = "Host dhund raha hai";
        workerScanning = workerClient.scanAndConnect();
        if (workerScanning) {
            try { ctx.startForegroundService(new Intent(ctx, WorkerForegroundService.class)); } catch (Exception ignored) {}
            log("Searching for Host over BLE");
            return "{\"ok\":true}";
        }
        lastError = "Scan failed. Bluetooth on hai?";
        return "{\"error\":\"" + esc(lastError) + "\"}";
    }
    @JavascriptInterface public String disconnectWorker() {
        if (workerClient != null) workerClient.disconnect();
        workerConnected = false; workerScanning = false;
        workerApproved = false; workerWorking = false; workerPausedByHost = false;
        workerLastEvent = "Worker disconnect kar diya";
        try { ctx.stopService(new Intent(ctx, WorkerForegroundService.class)); } catch (Exception ignored) {}
        return "{\"ok\":true}";
    }

    private void sendChunkedHost(String addr, String wire) {
        if (host == null) return;
        int payload = Math.max(20, Math.min(244, host.mtuFor(addr) - 3));
        for (byte[] c : Chunking.split(wire.getBytes(StandardCharsets.UTF_8), payload)) host.send(addr, c);
    }
    private void sendToWorker(String addr, Core.MessageType type, String payload) {
        Core.Message m = new Core.Message(UUID.randomUUID().toString(),
            session == null ? "" : session.info().sessionId, addr, type, seq.getAndIncrement(), payload);
        sendChunkedHost(addr, MessageProtocol.encode(m));
    }
    private void sendToHost(Core.MessageType type, String payload) {
        if (workerClient == null) return;
        Core.Message m = new Core.Message(UUID.randomUUID().toString(), "", "self", type, seq.getAndIncrement(), payload);
        int chunkPayload = Math.max(20, Math.min(244, workerClient.currentMtu() - 3));
        for (byte[] c : Chunking.split(MessageProtocol.encode(m).getBytes(StandardCharsets.UTF_8), chunkPayload))
            workerClient.send(c);
    }
    private void onHostMessage(String addr, byte[] data) {
        Chunking.Reassembler r;
        synchronized (hostRx) { r = hostRx.get(addr); if (r == null) { r = new Chunking.Reassembler(); hostRx.put(addr, r); } }
        byte[] full = r.accept(data);
        if (full == null) return;
        Core.Message m = MessageProtocol.decode(new String(full, StandardCharsets.UTF_8));
        if (m == null || !hostDeduper.accept(m)) return;
        registry.touch(addr);
        if (m.type == Core.MessageType.HELLO) {
            String[] p = m.payload.split("\\|", -1);
            Core.WorkerInfo w;
            synchronized (pending) { w = pending.get(addr); }
            if (w == null) w = registry.get(addr);
            if (w != null && p.length >= 4) {
                w.displayName = p[0]; w.deviceModel = p[1];
                try { w.batteryPercent = Integer.parseInt(p[2]); w.benchmarkOpsPerSec = Double.parseDouble(p[3]); }
                catch (Exception ignored) {}
                log("Worker identified: " + w.displayName + " benchmark " + Math.round(w.benchmarkOpsPerSec));
            }
        } else if (m.type == Core.MessageType.TASK_PROGRESS) {
            String[] p = m.payload.split("\\|", -1);
            Core.WorkerInfo w = registry.get(addr);
            if (w != null && p.length >= 3) {
                try {
                    w.currentTaskChecked = Long.parseLong(p[1]);
                    w.lastRatePerSec = Double.parseDouble(p[2]);
                    w.state = Core.WorkerState.WORKING;
                } catch (Exception ignored) {}
            }
        } else if (m.type == Core.MessageType.TASK_RESULT) {
            String[] p = m.payload.split("\\|", -1);
            if (p.length >= 5 && scheduler != null) {
                boolean f = Boolean.parseBoolean(p[1]);
                long fi = Long.parseLong(p[2]); long n = Long.parseLong(p[3]); double rate = Double.parseDouble(p[4]);
                if (scheduler.complete(p[0], addr, f, fi, n)) {
                    checked += n;
                    Core.WorkerInfo w = registry.get(addr);
                    if (w != null) { w.completedCandidates += n; w.currentTaskChecked = 0;
                        w.lastRatePerSec = rate; w.state = Core.WorkerState.IDLE; }
                    if (session != null) session.addCompleted(n, f);
                    if (f) {
                        found = true; foundIndex = fi;
                        try {
                            foundCandidate = wordList != null ? wordList.get((int) fi)
                                    : RouterSimulator.candidateForIndex(fi, sessionDigits);
                        } catch (Exception ignored) {}
                        log("Match found by worker: " + foundCandidate + " at index " + fi);
                        stopFlag.set(true);
                    }
                    else assignNextToWorker(addr);
                }
            }
        } else if (m.type == Core.MessageType.HEARTBEAT) {
            Core.WorkerInfo w = registry.get(addr);
            if (w != null) { String[] p = m.payload.split("\\|", -1);
                try { w.batteryPercent = Integer.parseInt(p[0]); } catch (Exception ignored) {} }
        }
    }
    private void onWorkerMessage(byte[] data) {
        byte[] full = workerRx.accept(data);
        if (full == null) return;
        Core.Message m = MessageProtocol.decode(new String(full, StandardCharsets.UTF_8));
        if (m == null || !workerDeduper.accept(m)) return;
        if (m.type == Core.MessageType.WELCOME) {
            workerApproved = true;
            String[] p = m.payload.split("\\|", -1);
            if (p.length >= 2) workerHostName = p[1];
            workerLastEvent = "Host ne approve kar diya, task ka wait hai";
            log("Host approved this phone as worker");
        } else if (m.type == Core.MessageType.ASSIGN_TASK) {
            String[] p = m.payload.split("\\|", -1);
            if (p.length >= 5) {
                workerApproved = true; workerWorking = true; workerPausedByHost = false;
                workerTaskId = p[0];
                try { workerTaskStart = Long.parseLong(p[2]); workerTaskEnd = Long.parseLong(p[3]); }
                catch (Exception ignored) { workerTaskStart = 0; workerTaskEnd = 0; }
                workerTaskChecked = 0;
                workerLastEvent = "Host se task mila, kaam chal raha hai";
                paused = false;
                stopFlag.set(false);
                new Thread(() -> runWorkerTask(p)).start();
            }
        } else if (m.type == Core.MessageType.STOP_ALL) {
            stopFlag.set(true); paused = false; workerWorking = false; workerPausedByHost = false;
            workerLastEvent = "Host ne Stop All bheja";
            log("Host sent STOP_ALL");
        } else if (m.type == Core.MessageType.PAUSE) {
            paused = true; workerPausedByHost = true;
            workerLastEvent = "Host ne pause kiya hai";
        } else if (m.type == Core.MessageType.CONTINUE) {
            paused = false; workerPausedByHost = false;
            workerLastEvent = "Host ne continue kiya hai";
        }
    }
    private void runWorkerTask(String[] p) {
        String taskId = p[0];
        boolean wl = "WORDLIST".equals(p[1]);
        int digits = wl ? 0 : Integer.parseInt(p[1]);
        long start = Long.parseLong(p[2]), end = Long.parseLong(p[3]); String hash = p[4];
        java.util.List<String> words = null;
        if (wl && p.length >= 6) {
            String decoded = new String(android.util.Base64.decode(p[5], android.util.Base64.NO_WRAP), StandardCharsets.UTF_8);
            words = java.util.Arrays.asList(decoded.split("\n", -1));
        }
        long n = 0; boolean f = false; long fi = -1; long t0 = System.nanoTime();
        for (long i = start; i < end && !stopFlag.get(); i++) {
            while (paused && !stopFlag.get()) sleep(200);
            n++; workerTaskChecked = n;
            if ((n & 1023) == 0) {
                double el = (System.nanoTime() - t0) / 1e9;
                if (el > 0) localRate = n / el;
            }
            if (n % 5000 == 0)
                sendToHost(Core.MessageType.TASK_PROGRESS, taskId + "|" + n + "|" + localRate);
            String cand = wl ? (words != null && i - start < words.size() ? words.get((int)(i - start)) : "")
                             : RouterSimulator.candidateForIndex(i, digits);
            if (sha256(cand).equals(hash)) { f = true; fi = i; foundCandidate = cand; break; }
        }
        double secs = (System.nanoTime() - t0) / 1e9;
        localRate = secs > 0 ? n / secs : 0;
        workerTaskChecked = n; workerTotalChecked += n; workerWorking = false;
        workerLastEvent = f ? "Match mil gaya, Host ko bhej diya"
            : "Task complete, Host ko result bhej diya, agle task ka wait hai";
        sendToHost(Core.MessageType.TASK_RESULT, taskId + "|" + f + "|" + fi + "|" + n + "|" + localRate);
    }
    private void assignNextToWorker(String addr) {
        if (scheduler == null || session == null || stopFlag.get()) return;
        if (session.info().state != Core.SessionState.RUNNING) return;
        Core.SimTask t = scheduler.assignNext(addr, 120000);
        if (t == null) return;
        Core.WorkerInfo w = registry.get(addr);
        if (w != null) w.state = Core.WorkerState.WORKING;
        if (wordList != null) {
            StringBuilder wb = new StringBuilder();
            for (long i = t.rangeStart; i < t.rangeEnd; i++) { if (i > t.rangeStart) wb.append("\n"); wb.append(wordList.get((int) i)); }
            String b64 = android.util.Base64.encodeToString(wb.toString().getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
            sendToWorker(addr, Core.MessageType.ASSIGN_TASK,
                t.taskId + "|WORDLIST|" + t.rangeStart + "|" + t.rangeEnd + "|" + syntheticHash + "|" + b64);
        } else {
            sendToWorker(addr, Core.MessageType.ASSIGN_TASK,
                t.taskId + "|" + sessionDigits + "|" + t.rangeStart + "|" + t.rangeEnd + "|" + syntheticHash);
        }
    }

    // ---------- Benchmark / simulator session (async, live) ----------
    @JavascriptInterface public String runBenchmark() {
        new Thread(() -> {
            BenchmarkEngine.Result r = BenchmarkEngine.run(1000);
            localBenchmark = r.opsPerSec;
            log("Benchmark: " + Math.round(r.opsPerSec) + " ops/sec");
        }).start();
        return "{\"ok\":true,\"started\":true}";
    }
    @JavascriptInterface public synchronized String startSimulator(int digits, String syntheticCredential,
            int lockoutAfter, long lockoutMs) {
        if (sessionThread != null && sessionThread.isAlive()) return "{\"error\":\"Session already running\"}";
        if (digits < 1 || digits > 8) return "{\"error\":\"Digits 1 to 8\"}";
        if (syntheticCredential == null || syntheticCredential.length() != digits
                || !syntheticCredential.matches("[0-9]+"))
            return "{\"error\":\"Test credential must be \" + digits + \" digits\"}";
        long total = 1; for (int i = 0; i < digits; i++) total *= 10;
        String sid = UUID.randomUUID().toString().substring(0, 8);
        session = new SessionManager(sid);
        session.start(Core.TargetMode.SIMULATOR, total);
        scheduler = new WorkScheduler(sid, total);
        int taskCount = (int) Math.min(200, Math.max(10, total / 5000));
        scheduler.planTasks(taskCount);
        wordList = null; sessionMode = "numeric"; foundCandidate = ""; sessionDigits = digits; checked = 0; lockouts = 0; found = false; foundIndex = -1;
        paused = false; stopFlag.set(false);
        sessionStartMs = System.currentTimeMillis(); sessionEndMs = 0;
        syntheticHash = sha256(syntheticCredential);
        RouterSimulator sim = new RouterSimulator(syntheticCredential, lockoutAfter, lockoutMs);
        for (Core.WorkerInfo w : registry.all())
            if (w.state == Core.WorkerState.IDLE) assignNextToWorker(w.workerId);
        sessionThread = new Thread(() -> runLocalSession(sim, digits));
        sessionThread.start();
        log("Simulator session started: " + digits + "-digit range, " + total + " candidates");
        return "{\"ok\":true,\"sessionId\":\"" + sid + "\",\"total\":" + total + "}";
    }
    private void runLocalSession(RouterSimulator sim, int digits) {
        long localCheckedWindow = 0; long windowStart = System.nanoTime();
        while (!stopFlag.get()) {
            while (paused && !stopFlag.get()) sleep(200);
            if (stopFlag.get()) break;
            Core.SimTask task = scheduler.assignNext("local", 120000);
            if (task == null) {
                if (scheduler.pendingTasks() == 0) break;
                int rq = scheduler.requeueExpired(System.currentTimeMillis());
                if (rq > 0) log(rq + " expired task(s) requeued");
                sleep(300); continue;
            }
            long n = 0;
            for (long i = task.rangeStart; i < task.rangeEnd && !stopFlag.get(); i++) {
                while (paused && !stopFlag.get()) sleep(200);
                while (true) {
                    String cand = wordList != null ? wordList.get((int) i) : RouterSimulator.candidateForIndex(i, digits);
                    RouterSimulator.Result r = sim.check(cand);
                    if (r == RouterSimulator.Result.LOCKED_OUT) {
                        lockouts++;
                        log("Lockout detected, auto-waiting " + sim.lockoutRemainingMs() + " ms");
                        sleep(Math.min(sim.lockoutRemainingMs() + 10, 65000));
                        if (stopFlag.get()) break;
                        continue;
                    }
                    n++; checked++; localCheckedWindow++;
                    if (r == RouterSimulator.Result.MATCH) { found = true; foundIndex = i; foundCandidate = cand; }
                    break;
                }
                if (found) break;
                if (localCheckedWindow >= 2000) {
                    double secs = (System.nanoTime() - windowStart) / 1e9;
                    if (secs > 0) localRate = localCheckedWindow / secs;
                    localCheckedWindow = 0; windowStart = System.nanoTime();
                }
            }
            scheduler.complete(task.taskId, "local", found, foundIndex, n);
            if (session != null) session.addCompleted(n, found);
            if (found) { log("Match found at index " + foundIndex); break; }
        }
        if (scheduler != null) scheduler.cancelPending();
        for (Core.WorkerInfo w : registry.all()) {
            Core.WorkerInfo live = registry.get(w.workerId);
            if (live != null) { live.currentTaskChecked = 0;
                if (live.state == Core.WorkerState.WORKING) live.state = Core.WorkerState.IDLE; }
        }
        if (host != null) for (Core.WorkerInfo w : registry.all())
            sendToWorker(w.workerId, Core.MessageType.STOP_ALL, "session-end");
        if (session != null) session.stopAll();
        sessionEndMs = System.currentTimeMillis();
        saveReportQuiet();
        log("Session ended. Checked " + checked + ", found=" + found + ", lockouts=" + lockouts);
    }
    /** Own clean wordlist mode: user-supplied candidates checked only against
     *  the synthetic simulator credential set in the app. No real network. */
    @JavascriptInterface public synchronized String startWordlist(String targetCredential, String wordsText,
            int lockoutAfter, long lockoutMs) {
        if (sessionThread != null && sessionThread.isAlive()) return "{\"error\":\"Session already running\"}";
        if (targetCredential == null || targetCredential.isEmpty()) return "{\"error\":\"Set the synthetic target credential first\"}";
        if (wordsText == null || wordsText.trim().isEmpty()) return "{\"error\":\"Word list is empty\"}";
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        for (String line : wordsText.split("\\r?\\n")) {
            String w = line.trim();
            if (!w.isEmpty() && w.length() <= 64) set.add(w);
            if (set.size() >= 100000) break;
        }
        if (set.isEmpty()) return "{\"error\":\"No valid words in list\"}";
        wordList = new ArrayList<>(set);
        long total = wordList.size();
        String sid = UUID.randomUUID().toString().substring(0, 8);
        session = new SessionManager(sid);
        session.start(Core.TargetMode.SIMULATOR, total);
        scheduler = new WorkScheduler(sid, total);
        scheduler.planTasks((int) Math.min(200, Math.max(Math.min(total, 10), total / 200)));
        sessionMode = "wordlist"; sessionDigits = 0; checked = 0; lockouts = 0; found = false; foundIndex = -1; foundCandidate = "";
        paused = false; stopFlag.set(false);
        sessionStartMs = System.currentTimeMillis(); sessionEndMs = 0;
        syntheticHash = sha256(targetCredential);
        RouterSimulator sim = new RouterSimulator(targetCredential, lockoutAfter, lockoutMs);
        for (Core.WorkerInfo w : registry.all())
            if (w.state == Core.WorkerState.IDLE) assignNextToWorker(w.workerId);
        sessionThread = new Thread(() -> runLocalSession(sim, 0));
        sessionThread.start();
        log("Wordlist session started: total words " + total + " (deduplicated)");
        return "{\"ok\":true,\"sessionId\":\"" + sid + "\",\"mode\":\"wordlist\",\"total\":" + total + ",\"totalWords\":" + total + "}";
    }
    @JavascriptInterface public String pauseSession() {
        paused = true; if (session != null) session.pause();
        if (host != null) for (Core.WorkerInfo w : registry.all()) sendToWorker(w.workerId, Core.MessageType.PAUSE, "");
        log("Session paused"); return "{\"ok\":true}";
    }
    @JavascriptInterface public String continueSession() {
        paused = false; if (session != null) session.continueSession();
        if (host != null) for (Core.WorkerInfo w : registry.all()) sendToWorker(w.workerId, Core.MessageType.CONTINUE, "");
        log("Session continued"); return "{\"ok\":true}";
    }
    @JavascriptInterface public String stopAll() {
        stopFlag.set(true); paused = false;
        if (host != null) for (Core.WorkerInfo w : registry.all()) sendToWorker(w.workerId, Core.MessageType.STOP_ALL, "");
        log("STOP_ALL sent"); return "{\"ok\":true}";
    }
    @JavascriptInterface public String espLabAllowed(String ssid, boolean ownerConfirmedLab) {
        return String.valueOf(RouterSimulator.isEspLabAllowed(ssid, ownerConfirmedLab));
    }
    /** Pick own ESP (random SSID ok) from the real scan list. Owner
     *  confirmation is mandatory; selection only labels the lab network
     *  for the simulator demo, no real-network guessing happens. */
    @JavascriptInterface public synchronized String selectEsp(String ssid, String bssid, boolean ownerConfirmed) {
        if (!ownerConfirmed) return "{\"error\":\"Owner confirmation lazmi hai: ye mera apna ESP lab hai\"}";
        if (ssid == null || ssid.trim().isEmpty()) return "{\"error\":\"Hidden SSID select nahi ho sakta, ESP ka naam scan list mein ana chahiye\"}";
        if (bssid == null || bssid.trim().isEmpty()) return "{\"error\":\"BSSID missing hai, dobara scan karo\"}";
        String key = ssid + "|" + bssid.toLowerCase();
        boolean inScan = lastScanKeys.contains(key);
        if (!inScan) {
            String suffix = "|" + bssid.toLowerCase();
            synchronized (lastScanKeys) {
                for (String k : lastScanKeys) if (k.endsWith(suffix)) { inScan = true; break; }
            }
        }
        if (!inScan)
            return "{\"error\":\"Ye network last scan list mein nahi hai. Pehle Scan Wi-Fi karo, phir list se apna ESP select karo\"}";
        selectedEspSsid = ssid; selectedEspBssid = bssid;
        String caps = scanCapabilities.get(bssid.toLowerCase());
        selectedEspCapabilities = caps == null ? "" : caps;
        selectedEspOwnerConfirmed = true; selectedEspAt = System.currentTimeMillis();
        lastError = "";
        log("ESP lab selected by owner: " + ssid + " (" + bssid + ")");
        return "{\"ok\":true,\"ssid\":\"" + esc(ssid) + "\",\"bssid\":\"" + esc(bssid) + "\"}";
    }
    @JavascriptInterface public synchronized String clearSelectedEsp() {
        selectedEspSsid = ""; selectedEspBssid = ""; selectedEspCapabilities = "";
        selectedEspOwnerConfirmed = false; selectedEspAt = 0;
        log("ESP lab selection cleared");
        return "{\"ok\":true}";
    }

    // ---------- Report / storage / share ----------
    private SessionStore store() { return new SessionStore(new File(ctx.getFilesDir(), "reports")); }
    private ReportGenerator.Extras reportExtras() {
        ReportGenerator.Extras x = new ReportGenerator.Extras();
        x.sessionMode = sessionMode;
        x.totalWords = "wordlist".equals(sessionMode) && session != null
                ? session.info().totalCandidates : 0;
        x.checked = checked;
        x.lockouts = lockouts;
        x.foundCandidate = foundCandidate;
        x.espSsid = selectedEspOwnerConfirmed ? selectedEspSsid : "";
        x.espBssid = selectedEspOwnerConfirmed ? selectedEspBssid : "";
        return x;
    }
    private void saveReportQuiet() {
        try { if (session != null) { store().saveReport(session.info(), registry.all(), reportExtras());
            store().saveCsv(session.info(), registry.all(), reportExtras()); } }
        catch (Exception ignored) {}
    }
    @JavascriptInterface public String exportReport(String format) {
        if (session == null) return "{\"error\":\"No session yet\"}";
        try {
            File f = "csv".equals(format) ? store().saveCsv(session.info(), registry.all(), reportExtras())
                                          : store().saveReport(session.info(), registry.all(), reportExtras());
            log("Report exported: " + f.getName());
            return "{\"ok\":true,\"path\":\"" + esc(f.getAbsolutePath()) + "\"}";
        } catch (Exception e) { return "{\"error\":\"" + esc(String.valueOf(e)) + "\"}"; }
    }
    @JavascriptInterface public String reportJson() {
        if (session == null) return "{\"error\":\"No session yet\"}";
        return ReportGenerator.toJson(session.info(), registry.all(), reportExtras());
    }
    @JavascriptInterface public void shareReport() {
        String text = session == null ? "WiFiGuard: no session yet"
            : ReportGenerator.toCsv(session.info(), registry.all(), reportExtras());
        activity.runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain"); i.putExtra(Intent.EXTRA_SUBJECT, "WiFiGuard Report");
            i.putExtra(Intent.EXTRA_TEXT, text);
            activity.startActivity(Intent.createChooser(i, "Share WiFiGuard report"));
        });
    }
    @JavascriptInterface public String clearHistory() {
        int n = store().clearHistory(); log("History cleared: " + n + " files");
        return "{\"ok\":true,\"deleted\":" + n + "}";
    }
    @JavascriptInterface public String historyJson() {
        File[] files = new File(ctx.getFilesDir(), "reports").listFiles();
        if (files != null) java.util.Arrays.sort(files,
                (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        StringBuilder j = new StringBuilder("[");
        if (files != null) for (int i = 0; i < files.length; i++) {
            if (i > 0) j.append(",");
            j.append("{\"name\":\"").append(esc(files[i].getName())).append("\",\"bytes\":").append(files[i].length()).append("}");
        }
        return j.append("]").toString();
    }
    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (byte b : d) h.append(String.format("%02x", b));
            return h.toString();
        } catch (Exception e) { return ""; }
    }
    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
