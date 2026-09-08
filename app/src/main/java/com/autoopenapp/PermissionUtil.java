package com.autoopenapp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityManager;

import java.util.List;
import java.util.Locale;

final class PermissionUtil {
    private PermissionUtil() {
    }

    static boolean isExactAlarmReady(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        return alarmManager != null && alarmManager.canScheduleExactAlarms();
    }

    static Intent exactAlarmIntent(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return null;
        }
        return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri(context));
    }

    static boolean hasOverlay(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        if (Settings.canDrawOverlays(context)) {
            return true;
        }
        try {
            AppOpsManager appOpsManager = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            return appOpsManager != null && appOpsManager.checkOpNoThrow(
                    AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                    Process.myUid(),
                    context.getPackageName()
            ) == AppOpsManager.MODE_ALLOWED;
        } catch (Exception ignored) {
            return false;
        }
    }

    static Intent overlayIntent(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return null;
        }
        return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(context));
    }

    static boolean isBatteryUnrestricted(Context context) {
        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return powerManager == null || powerManager.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    @SuppressLint("BatteryLife")
    static Intent batteryIntent(Context context) {
        return new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context));
    }

    static boolean hasNotifications(Context context) {
        return areAppNotificationsEnabled(context) && isLaunchChannelReady(context);
    }

    static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean areAppNotificationsEnabled(Context context) {
        if (!hasNotificationPermission(context)) {
            return false;
        }
        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        return notificationManager != null && notificationManager.areNotificationsEnabled();
    }

    static boolean isLaunchChannelReady(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return true;
        }
        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            return false;
        }
        android.app.NotificationChannel channel =
                notificationManager.getNotificationChannel(TargetLauncher.CHANNEL_ID);
        return channel != null && channel.getImportance() >= NotificationManager.IMPORTANCE_HIGH;
    }

    static Intent appNotificationSettingsIntent(Context context) {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        return intent;
    }

    static Intent launchChannelSettingsIntent(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return appNotificationSettingsIntent(context);
        }
        Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        intent.putExtra(Settings.EXTRA_CHANNEL_ID, TargetLauncher.CHANNEL_ID);
        return intent;
    }

    static boolean hasUsageAccess(Context context) {
        try {
            AppOpsManager appOpsManager = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            return appOpsManager != null && appOpsManager.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.getPackageName()
            ) == AppOpsManager.MODE_ALLOWED;
        } catch (Exception ignored) {
            return false;
        }
    }

    static Intent usageAccessIntent(Context context) {
        // Some vendor Settings apps, including the current CP05 build, do not resolve
        // ACTION_USAGE_ACCESS_SETTINGS when a package: data Uri is attached. The plain action
        // opens the usage-access list reliably; the user then enables AutoOpenApp there.
        return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
    }

    static boolean hasAccessibilityAccess(Context context) {
        if (TargetCleanupAccessibilityService.isConnected()) {
            return true;
        }
        AccessibilityManager manager =
                (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager == null || !manager.isEnabled()) {
            return false;
        }
        List<AccessibilityServiceInfo> services = manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        );
        if (services == null) {
            return false;
        }
        String expectedPackage = context.getPackageName();
        String expectedName = TargetCleanupAccessibilityService.class.getName();
        for (AccessibilityServiceInfo service : services) {
            if (service.getResolveInfo() == null || service.getResolveInfo().serviceInfo == null) {
                continue;
            }
            android.content.pm.ServiceInfo info = service.getResolveInfo().serviceInfo;
            String actualName = info.name == null ? "" : info.name;
            if (actualName.startsWith(".")) {
                actualName = info.packageName + actualName;
            }
            if (expectedPackage.equals(info.packageName) && expectedName.equals(actualName)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasAccessibilityShortcutConfigured(Context context) {
        String targets = Settings.Secure.getString(
                context.getContentResolver(),
                "accessibility_shortcut_target_service"
        );
        if (TextUtils.isEmpty(targets)) {
            return false;
        }
        ComponentName expected = new ComponentName(
                context,
                TargetCleanupAccessibilityService.class
        );
        return targets.contains(expected.flattenToString())
                || targets.contains(expected.flattenToShortString());
    }

    static Intent accessibilitySettingsIntent(Context context) {
        return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
    }

    static Intent oemAutoStartIntent(Context context) {
        String manufacturer = Build.MANUFACTURER == null
                ? ""
                : Build.MANUFACTURER.toLowerCase(Locale.US);
        Intent intent = new Intent();
        if (manufacturer.contains("xiaomi") || manufacturer.contains("redmi")) {
            intent.setComponent(new ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
            ));
        } else if (manufacturer.contains("huawei") || manufacturer.contains("honor")) {
            intent.setComponent(new ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            ));
        } else if (manufacturer.contains("oppo") || manufacturer.contains("realme")) {
            intent.setComponent(new ComponentName(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"
            ));
        } else if (manufacturer.contains("vivo") || manufacturer.contains("iqoo")) {
            intent.setComponent(new ComponentName(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
            ));
        } else if (manufacturer.contains("samsung")) {
            intent.setComponent(new ComponentName(
                    "com.samsung.android.lool",
                    "com.samsung.android.sm.ui.battery.BatteryActivity"
            ));
        }
        if (intent.getComponent() != null) {
            return intent;
        }
        return appDetailsIntent(context);
    }

    static boolean canFullScreen(Context context) {
        if (Build.VERSION.SDK_INT < 34) {
            return true;
        }
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        return notificationManager != null && notificationManager.canUseFullScreenIntent();
    }

    static Intent fullScreenIntent(Context context) {
        if (Build.VERSION.SDK_INT < 34) {
            return null;
        }
        return new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri(context));
    }

    static Intent appDetailsIntent(Context context) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context));
    }

    static boolean allCriticalReady(Context context) {
        return isExactAlarmReady(context)
                && hasOverlay(context)
                && isBatteryUnrestricted(context)
                && hasNotifications(context)
                && canFullScreen(context)
                && hasUsageAccess(context)
                && hasAccessibilityAccess(context);
    }

    private static Uri packageUri(Context context) {
        return Uri.parse("package:" + context.getPackageName());
    }
}
