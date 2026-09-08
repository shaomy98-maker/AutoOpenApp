package com.autoopenapp;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;

final class TargetCleanupScheduler {
    static final String EXTRA_PACKAGE = "cleanup_package";
    static final String EXTRA_ALARM_VALUE = "cleanup_alarm_value";

    private static final String ACTION_CLEANUP = "com.autoopenapp.action.TARGET_CLEANUP";
    private static final int REQUEST_CODE = 9300;
    private static final long CLEANUP_DELAY_MILLIS = 60_000L;

    private TargetCleanupScheduler() {
    }

    static boolean schedule(Context context, String packageName, String alarmValue) {
        String targetPackage = packageName == null ? "" : packageName.trim();
        if (TextUtils.isEmpty(targetPackage)) {
            RunLog.i(context, "未安排目标清理：目标包名为空");
            return false;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            RunLog.i(context, "未安排目标清理：AlarmManager 不可用");
            return false;
        }

        String cleanAlarmValue = alarmValue == null ? "" : alarmValue;
        String identity = targetPackage + "|" + cleanAlarmValue;
        Intent intent = new Intent(context, TargetCleanupReceiver.class)
                .setAction(ACTION_CLEANUP)
                .setData(Uri.parse(AlarmIdentity.cleanupOperation(identity)))
                .putExtra(EXTRA_PACKAGE, targetPackage)
                .putExtra(EXTRA_ALARM_VALUE, cleanAlarmValue);
        PendingIntent operation = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        long triggerElapsed = SystemClock.elapsedRealtime() + CLEANUP_DELAY_MILLIS;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerElapsed,
                        operation
                );
                RunLog.i(context, "精确闹钟权限不可用，已安排近似目标清理 triggerElapsed="
                        + triggerElapsed + " package=" + targetPackage + " value=" + cleanAlarmValue);
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerElapsed,
                        operation
                );
                RunLog.i(context, "已安排系统级目标清理，1 分钟后执行 triggerElapsed="
                        + triggerElapsed + " package=" + targetPackage + " value=" + cleanAlarmValue);
            }
            return true;
        } catch (SecurityException e) {
            try {
                alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerElapsed,
                        operation
                );
                RunLog.i(context, "目标清理精确闹钟被拒绝，已降级为近似闹钟 package="
                        + targetPackage + " value=" + cleanAlarmValue);
                return true;
            } catch (RuntimeException fallbackError) {
                RunLog.e(context, "目标清理闹钟安排失败 package=" + targetPackage, fallbackError);
                return false;
            }
        } catch (RuntimeException e) {
            RunLog.e(context, "目标清理闹钟安排失败 package=" + targetPackage, e);
            return false;
        }
    }
}
