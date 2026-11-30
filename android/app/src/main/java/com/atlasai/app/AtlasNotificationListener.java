package com.atlasai.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Odak seansı ya da çalışma odası sırasında gelen bildirimleri yakalar ve gizler.
 * Android 8+ cihazlarda bildirimler silinmez, seans bitince geri gelecek şekilde ertelenir.
 * Yalnızca kullanıcı "Bildirim erişimi" ayarından ATLAS AI'ı açtıysa çalışır.
 */
public class AtlasNotificationListener extends NotificationListenerService {

    static final String PREFS = "atlas_notification_hush";
    static final String KEY_UNTIL = "until";
    static final String KEY_COUNT = "count";

    private static AtlasNotificationListener instance;

    @Override
    public void onListenerConnected() {
        instance = this;
        if (isHushing(this)) hushAll();
    }

    @Override
    public void onListenerDisconnected() {
        if (instance == this) instance = null;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (isHushing(this)) hush(sbn);
    }

    static boolean isHushing(Context context) {
        return prefs(context).getLong(KEY_UNTIL, 0) > System.currentTimeMillis();
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Seansı başlatır: şu an bekleyen bildirimleri de gizler. */
    static void begin(Context context, long untilMs) {
        SharedPreferences p = prefs(context);
        boolean already = p.getLong(KEY_UNTIL, 0) > System.currentTimeMillis();
        SharedPreferences.Editor e = p.edit().putLong(KEY_UNTIL, untilMs);
        if (!already) e.putInt(KEY_COUNT, 0);
        e.apply();
        AtlasNotificationListener l = instance;
        if (l != null) {
            l.hushAll();
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(new ComponentName(context, AtlasNotificationListener.class));
            } catch (RuntimeException ignored) {
                // izin yoksa sessizce geç
            }
        }
    }

    /** Seansı bitirir; ertelenen bildirimler geri gelir. */
    static void end(Context context) {
        prefs(context).edit().putLong(KEY_UNTIL, 0).apply();
        AtlasNotificationListener l = instance;
        if (l == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            StatusBarNotification[] snoozed = l.getSnoozedNotifications();
            if (snoozed == null) return;
            // Ertelenenleri hemen geri getirmek için çok kısa ertele
            for (StatusBarNotification s : snoozed) {
                if (!s.getPackageName().equals(context.getPackageName())) {
                    l.snoozeNotification(s.getKey(), 1);
                }
            }
        } catch (RuntimeException ignored) {
            // bazı cihazlar ertelenmiş listeyi vermez; süre dolunca zaten geri gelir
        }
    }

    static int hushedCount(Context context) {
        return prefs(context).getInt(KEY_COUNT, 0);
    }

    private void hushAll() {
        try {
            StatusBarNotification[] list = getActiveNotifications();
            if (list == null) return;
            for (StatusBarNotification s : list) hush(s);
        } catch (RuntimeException ignored) {
            // bağlantı kopmuş olabilir
        }
    }

    private void hush(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (sbn.getPackageName().equals(getPackageName())) return;
        // Müzik çalar, gezinme, arama gibi kalıcı bildirimlere dokunma
        if (!sbn.isClearable()) return;
        long left = prefs(this).getLong(KEY_UNTIL, 0) - System.currentTimeMillis();
        if (left <= 0) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                snoozeNotification(sbn.getKey(), left);
            } else {
                cancelNotification(sbn.getKey());
            }
            SharedPreferences p = prefs(this);
            p.edit().putInt(KEY_COUNT, p.getInt(KEY_COUNT, 0) + 1).apply();
        } catch (RuntimeException ignored) {
            // bildirim bu arada kalkmış olabilir
        }
    }
}
