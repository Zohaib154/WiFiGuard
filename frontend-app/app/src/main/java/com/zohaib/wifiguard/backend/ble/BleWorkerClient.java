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
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;

import java.util.Collections;
import java.util.UUID;

/**
 * BLE GATT worker (central) client for WiFiGuard sessions. Scans for the host service,
 * connects, requests MTU 247, discovers services, subscribes to notifications on
 * NOTIFY_UUID, and writes outbound data to WRITE_UUID.
 */
@SuppressLint("MissingPermission")
public class BleWorkerClient {

    private static final UUID CCCD_UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int TARGET_MTU = 247;

    public interface Listener {
        void onMessage(byte[] data);
        void onConnected();
        void onDisconnected();
    }

    private final Context context;
    private final Listener listener;
    private final Object monitor = new Object();

    private BluetoothAdapter adapter;
    private android.bluetooth.le.BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeCharacteristic;
    private volatile boolean connected = false;
    private boolean scanning = false;
    private boolean stopped = false;

    public BleWorkerClient(Context ctx, Listener listener) {
        this.context = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean scanAndConnect() {
        synchronized (monitor) {
            if (connected || scanning) return true;
            BluetoothManager manager =
                    (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (manager == null) return false;
            adapter = manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return false;
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) return false;
            stopped = false;
            try {
                ScanFilter filter = new ScanFilter.Builder()
                        .setServiceUuid(new ParcelUuid(BleHostServer.SERVICE_UUID))
                        .build();
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build();
                scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
                scanning = true;
                return true;
            } catch (SecurityException e) {
                scanning = false;
                return false;
            }
        }
    }

    public boolean send(byte[] data) {
        if (data == null || data.length == 0) return false;
        synchronized (monitor) {
            if (!connected || gatt == null || writeCharacteristic == null) return false;
            try {
                int mtu = gatt.getMtu() > 0 ? gatt.getMtu() : 23;
                int maxPayload = mtu - 3;
                int offset = 0;
                while (offset < data.length) {
                    int len = Math.min(maxPayload, data.length - offset);
                    byte[] chunk = new byte[len];
                    System.arraycopy(data, offset, chunk, 0, len);
                    writeCharacteristic.setValue(chunk);
                    writeCharacteristic.setWriteType(
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                    if (!gatt.writeCharacteristic(writeCharacteristic)) return false;
                    offset += len;
                }
                return true;
            } catch (SecurityException e) {
                return false;
            }
        }
    }

    public void disconnect() {
        BluetoothGatt toClose;
        synchronized (monitor) {
            stopped = true;
            stopScanLocked();
            toClose = gatt;
            gatt = null;
            writeCharacteristic = null;
            connected = false;
        }
        if (toClose != null) {
            try {
                toClose.disconnect();
                toClose.close();
            } catch (SecurityException ignored) {
            }
        }
    }

    public boolean isConnected() {
        synchronized (monitor) {
            return connected;
        }
    }

    private void stopScanLocked() {
        if (scanning && scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (SecurityException ignored) {
            }
        }
        scanning = false;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result == null ? null : result.getDevice();
            if (device == null || device.getAddress() == null) return;
            boolean proceed;
            synchronized (monitor) {
                if (stopped || connected || !scanning) return;
                proceed = true;
                stopScanLocked();
            }
            if (!proceed) return;
            try {
                synchronized (monitor) {
                    gatt = device.connectGatt(context, false, gattCallback,
                            BluetoothDevice.TRANSPORT_LE);
                    if (gatt == null) safeDisconnected();
                }
            } catch (SecurityException e) {
                safeDisconnected();
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            synchronized (monitor) {
                scanning = false;
            }
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                try {
                    g.requestMtu(TARGET_MTU);
                } catch (SecurityException e) {
                    safeDisconnected();
                }
            } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                boolean wasConnected;
                synchronized (monitor) {
                    wasConnected = connected;
                    connected = false;
                    writeCharacteristic = null;
                }
                if (wasConnected || !stopped) safeDisconnected();
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            try {
                if (!g.discoverServices()) safeDisconnected();
            } catch (SecurityException e) {
                safeDisconnected();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                safeDisconnected();
                return;
            }
            BluetoothGattService service = g.getService(BleHostServer.SERVICE_UUID);
            if (service == null) {
                safeDisconnected();
                return;
            }
            BluetoothGattCharacteristic notify = service.getCharacteristic(
                    BleHostServer.NOTIFY_UUID);
            writeCharacteristic = service.getCharacteristic(BleHostServer.WRITE_UUID);
            if (notify == null || writeCharacteristic == null) {
                safeDisconnected();
                return;
            }
            try {
                g.setCharacteristicNotification(notify, true);
                BluetoothGattDescriptor cccd = notify.getDescriptor(CCCD_UUID);
                if (cccd == null) {
                    safeDisconnected();
                    return;
                }
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                if (!g.writeDescriptor(cccd)) safeDisconnected();
            } catch (SecurityException e) {
                safeDisconnected();
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor,
                                      int status) {
            if (BleHostServer.NOTIFY_UUID.equals(
                    descriptor.getCharacteristic().getUuid())
                    && status == BluetoothGatt.GATT_SUCCESS) {
                synchronized (monitor) {
                    connected = true;
                }
                safeConnected();
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                safeDisconnected();
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g,
                                            BluetoothGattCharacteristic characteristic,
                                            byte[] value) {
            if (BleHostServer.NOTIFY_UUID.equals(characteristic.getUuid()) && value != null) {
                try {
                    listener.onMessage(value);
                } catch (Exception ignored) {
                }
            }
        }
    };

    private void safeConnected() {
        try {
            listener.onConnected();
        } catch (Exception ignored) {
        }
    }

    private void safeDisconnected() {
        try {
            listener.onDisconnected();
        } catch (Exception ignored) {
        }
    }
}
