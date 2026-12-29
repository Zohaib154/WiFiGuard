package com.zohaib.wifiguard.backend.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.ParcelUuid;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * BLE GATT host (peripheral) for WiFiGuard sessions. Accepts worker connections,
 * receives writes on WRITE_UUID, and notifies data back via NOTIFY_UUID.
 * Thread-safety: all shared state guarded by a monitor; GATT callbacks arrive on the binder thread.
 */
@SuppressLint("MissingPermission")
public class BleHostServer {

    public static final UUID SERVICE_UUID =
            UUID.fromString("8f1a2b3c-4d5e-4f60-8a71-9b2c3d4e5f61");
    public static final UUID WRITE_UUID =
            UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    public static final UUID NOTIFY_UUID =
            UUID.fromString("b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e");
    private static final UUID CCCD_UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface Listener {
        void onWorkerMessage(String deviceAddress, byte[] data);
        void onWorkerConnected(String deviceAddress);
        void onWorkerDisconnected(String deviceAddress);
    }

    private final Context context;
    private final Listener listener;
    private final Object monitor = new Object();

    private BluetoothManager bluetoothManager;
    private BluetoothGattServer gattServer;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattCharacteristic notifyCharacteristic;

    /** deviceAddress -> connectionId (requesting device may reconnect with new id). */
    private final Map<String, Integer> connections = new HashMap<>();
    /** deviceAddress -> whether CCCD notifications are enabled. */
    private final Map<String, Boolean> notifying = new HashMap<>();

    private boolean started = false;

    public BleHostServer(Context ctx, Listener listener) {
        this.context = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean start() {
        synchronized (monitor) {
            if (started) return true;
            bluetoothManager =
                    (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bluetoothManager == null) return false;
            BluetoothAdapter adapter = bluetoothManager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return false;

            try {
                gattServer = bluetoothManager.openGattServer(context, gattCallback);
                if (gattServer == null) return false;

                BluetoothGattService service = new BluetoothGattService(
                        SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);

                BluetoothGattCharacteristic write = new BluetoothGattCharacteristic(
                        WRITE_UUID,
                        BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                        BluetoothGattCharacteristic.PERMISSION_WRITE);

                notifyCharacteristic = new BluetoothGattCharacteristic(
                        NOTIFY_UUID,
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                        BluetoothGattCharacteristic.PERMISSION_READ);

                BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(
                        CCCD_UUID,
                        BluetoothGattDescriptor.PERMISSION_READ
                                | BluetoothGattDescriptor.PERMISSION_WRITE);
                notifyCharacteristic.addDescriptor(cccd);

                service.addCharacteristic(write);
                service.addCharacteristic(notifyCharacteristic);
                gattServer.addService(service);

                advertiser = adapter.getBluetoothLeAdvertiser();
                if (advertiser != null) {
                    AdvertiseSettings settings = new AdvertiseSettings.Builder()
                            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setConnectable(true)
                            .setTimeout(0)
                            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                            .build();
                    AdvertiseData data = new AdvertiseData.Builder()
                            .setIncludeDeviceName(true)
                            .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                            .build();
                    advertiser.startAdvertising(settings, data, advertiseCallback);
                }
                started = true;
                return true;
            } catch (SecurityException e) {
                stopInternal();
                return false;
            }
        }
    }

    public void stop() {
        synchronized (monitor) {
            stopInternal();
        }
    }

    private void stopInternal() {
        try {
            if (advertiser != null) {
                advertiser.stopAdvertising(advertiseCallback);
            }
        } catch (Exception ignored) {
        }
        advertiser = null;
        try {
            if (gattServer != null) {
                gattServer.clearServices();
                gattServer.close();
            }
        } catch (Exception ignored) {
        }
        gattServer = null;
        connections.clear();
        notifying.clear();
        notifyCharacteristic = null;
        started = false;
    }

    /** Notify one connected worker. Returns true if the send was initiated. */
    public boolean send(String deviceAddress, byte[] data) {
        if (deviceAddress == null || data == null) return false;
        synchronized (monitor) {
            if (!started || gattServer == null || notifyCharacteristic == null) return false;
            if (!Boolean.TRUE.equals(notifying.get(deviceAddress))) return false;
            if (!connections.containsKey(deviceAddress)) return false;
            try {
                notifyCharacteristic.setValue(data);
                return gattServer.notifyCharacteristicChanged(
                        deviceOf(deviceAddress), notifyCharacteristic, false);
            } catch (SecurityException e) {
                return false;
            }
        }
    }

    /** Notify all connected, subscribed workers. Returns number of successful sends. */
    public int broadcast(byte[] data) {
        if (data == null) return 0;
        int count = 0;
        for (String addr : connectedAddresses()) {
            if (send(addr, data)) count++;
        }
        return count;
    }

    public int connectedCount() {
        synchronized (monitor) {
            return connections.size();
        }
    }

    private java.util.List<String> connectedAddresses() {
        synchronized (monitor) {
            return new java.util.ArrayList<>(connections.keySet());
        }
    }

    private BluetoothDevice deviceOf(String address) {
        try {
            return bluetoothManager.getAdapter().getRemoteDevice(address);
        } catch (Exception e) {
            return null;
        }
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartFailure(int errorCode) {
            // Advertising failure does not invalidate direct GATT connections.
        }
    };

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            if (device == null || device.getAddress() == null) return;
            String addr = device.getAddress();
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                synchronized (monitor) {
                    Integer existing = connections.get(addr);
                    int id = existing == null ? 1 : existing + 1;
                    connections.put(addr, id);
                    notifying.put(addr, Boolean.FALSE);
                }
                safeConnected(addr);
            } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                boolean removed;
                synchronized (monitor) {
                    removed = connections.remove(addr) != null;
                    notifying.remove(addr);
                }
                if (removed) safeDisconnected(addr);
            }
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                                             BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded,
                                             int offset, byte[] value) {
            if (device == null || descriptor == null) return;
            boolean enable = value != null && value.length > 0
                    && (value[0] & 0x01) != 0;
            synchronized (monitor) {
                notifying.put(device.getAddress(), enable);
            }
            if (responseNeeded) {
                try {
                    gattServer.sendResponse(device, requestId,
                            BluetoothGatt.GATT_SUCCESS, offset, value);
                } catch (SecurityException ignored) {
                }
            }
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                                 BluetoothGattCharacteristic characteristic,
                                                 boolean preparedWrite, boolean responseNeeded,
                                                 int offset, byte[] value) {
            if (device == null || characteristic == null
                    || !WRITE_UUID.equals(characteristic.getUuid())) {
                return;
            }
            if (responseNeeded) {
                try {
                    gattServer.sendResponse(device, requestId,
                            BluetoothGatt.GATT_SUCCESS, offset, value);
                } catch (SecurityException ignored) {
                }
            }
            if (value != null) {
                safeMessage(device.getAddress(), value);
            }
        }
    };

    private void safeConnected(String addr) {
        try {
            listener.onWorkerConnected(addr);
        } catch (Exception ignored) {
        }
    }

    private void safeDisconnected(String addr) {
        try {
            listener.onWorkerDisconnected(addr);
        } catch (Exception ignored) {
        }
    }

    private void safeMessage(String addr, byte[] data) {
        try {
            listener.onWorkerMessage(addr, data);
        } catch (Exception ignored) {
        }
    }
}
