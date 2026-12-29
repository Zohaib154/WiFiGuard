package com.zohaib.wifiguard.backend.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.UUID;

@SuppressLint("MissingPermission")
public class BleWorkerClient {

    public interface Listener {
        void onMessage(byte[] data);
        void onConnected();
        void onDisconnected();
        default void onScanTimeout() { onDisconnected(); }
    }

    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final Listener listener;
    private final BluetoothAdapter adapter;

    private BluetoothGatt gatt;
    private volatile boolean connected = false;
    private volatile boolean connecting = false;
    private volatile boolean shuttingDown = false;
    private volatile int mtu = 23;
    private volatile boolean notifyEnabled = false;

    private final Object writeLock = new Object();
    private final Queue<byte[]> writeQueue = new ArrayDeque<>();
    private boolean writeInProgress = false;

    private BluetoothLeScanner scanner;

    public BleWorkerClient(Context ctx, Listener listener) {
        this.context = ctx.getApplicationContext();
        this.listener = listener;
        BluetoothManager manager = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.adapter = manager != null ? manager.getAdapter() : null;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            stopScan();
            connecting = true;
            gatt = result.getDevice().connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        }

        @Override
        public void onScanFailed(int errorCode) {
            connecting = false;
        }
    };

    private void stopScan() {
        if (scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (Exception ignored) {
            }
            scanner = null;
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(247);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                boolean wasConnected = connected;
                connected = false;
                connecting = false;
                notifyEnabled = false;
                mtu = 23;
                synchronized (writeLock) {
                    writeQueue.clear();
                    writeInProgress = false;
                }
                closeGatt(); // always: a stale gatt blocks every reconnect
                if (!shuttingDown && wasConnected && listener != null) listener.onDisconnected();
                shuttingDown = false;
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int newMtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                mtu = newMtu;
            }
            if (gatt != null) {
                gatt.discoverServices();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                disconnectInternal();
                return;
            }
            BluetoothGattService svc = g.getService(BleHostServer.SERVICE_UUID);
            if (svc == null) {
                disconnectInternal();
                return;
            }
            BluetoothGattCharacteristic notifyChar = svc.getCharacteristic(BleHostServer.NOTIFY_UUID);
            if (notifyChar == null) {
                disconnectInternal();
                return;
            }
            if (!g.setCharacteristicNotification(notifyChar, true)) {
                disconnectInternal();
                return;
            }
            BluetoothGattDescriptor cccd = notifyChar.getDescriptor(CCCD_UUID);
            if (cccd == null) {
                disconnectInternal();
                return;
            }
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if (!g.writeDescriptor(cccd)) {
                disconnectInternal();
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (CCCD_UUID.equals(descriptor.getUuid())) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    notifyEnabled = true;
                    connected = true;
                    connecting = false;
                    if (listener != null) listener.onConnected();
                } else {
                    disconnectInternal();
                }
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            if (BleHostServer.WRITE_UUID.equals(characteristic.getUuid())) {
                synchronized (writeLock) {
                    writeInProgress = false;
                }
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    drainWriteQueue();
                } else {
                    synchronized (writeLock) {
                        writeQueue.clear();
                    }
                }
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            handleNotification(characteristic, value);
        }

        @Override
        @Deprecated
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            handleNotification(characteristic, characteristic.getValue());
        }

        private void handleNotification(BluetoothGattCharacteristic characteristic, byte[] value) {
            if (value != null && BleHostServer.NOTIFY_UUID.equals(characteristic.getUuid()) && listener != null) {
                listener.onMessage(value);
            }
        }
    };

    public boolean scanAndConnect() {
        if (adapter == null || !adapter.isEnabled() || gatt != null) {
            return false;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            return false;
        }
        ScanFilter filter = new ScanFilter.Builder()
                .setServiceUuid(ParcelUuid.fromString(BleHostServer.SERVICE_UUID.toString()))
                .build();
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        connecting = true;
        try {
            scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
            new Thread(() -> {
                try { Thread.sleep(30000); } catch (InterruptedException ignored) {}
                if (connecting && !connected && gatt == null) {
                    stopScan();
                    connecting = false;
                    if (listener != null) listener.onScanTimeout();
                }
            }).start();
            return true;
        } catch (Exception e) {
            connecting = false;
            return false;
        }
    }

    public boolean send(byte[] data) {
        if (!isConnected() || data == null || data.length == 0) {
            return false;
        }
        // Caller already chunked to (mtu - 3). Queue as-is: re-splitting
        // here would cut chunk headers and corrupt reassembly.
        synchronized (writeLock) {
            writeQueue.add(data);
        }
        drainWriteQueue();
        return true;
    }

    private void drainWriteQueue() {
        if (gatt == null || !connected) {
            synchronized (writeLock) {
                writeQueue.clear();
            }
            return;
        }
        byte[] next;
        synchronized (writeLock) {
            if (writeInProgress || writeQueue.isEmpty()) {
                return;
            }
            next = writeQueue.poll();
            writeInProgress = true;
        }
        BluetoothGattService svc = gatt.getService(BleHostServer.SERVICE_UUID);
        BluetoothGattCharacteristic writeChar = svc != null ? svc.getCharacteristic(BleHostServer.WRITE_UUID) : null;
        boolean ok = false;
        if (writeChar != null) {
            writeChar.setValue(next);
            writeChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            ok = gatt.writeCharacteristic(writeChar);
        }
        if (!ok) {
            synchronized (writeLock) {
                writeInProgress = false;
                writeQueue.clear();
            }
        }
    }

    public void disconnect() {
        disconnectInternal();
    }

    private void disconnectInternal() {
        connected = false;
        connecting = false;
        notifyEnabled = false;
        synchronized (writeLock) {
            writeQueue.clear();
            writeInProgress = false;
        }
        if (gatt != null) {
            shuttingDown = true;
            try {
                gatt.disconnect();
            } catch (Exception ignored) {
            }
            closeGatt();
            shuttingDown = false;
        }
        if (listener != null) {
            listener.onDisconnected();
        }
    }

    private void closeGatt() {
        if (gatt != null) {
            try {
                gatt.close();
            } catch (Exception ignored) {
            }
            gatt = null;
        }
    }

    public boolean isConnected() {
        return connected && notifyEnabled && gatt != null;
    }

    public int currentMtu() {
        return mtu;
    }
}
