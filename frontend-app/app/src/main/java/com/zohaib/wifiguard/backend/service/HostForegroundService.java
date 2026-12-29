package com.zohaib.wifiguard.backend.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Keeps the Host BLE session alive in background. */
public class HostForegroundService extends Service {
    public static final String CHANNEL = "wifiguard_host";
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "WiFiGuard Host", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        startForeground(1, b.setContentTitle("WiFiGuard Host running")
            .setContentText("BLE session active").setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).build());
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
