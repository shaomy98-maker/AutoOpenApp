package com.autoopenapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

public class TargetCleanupReceiver extends BroadcastReceiver {
    private static final long SCREEN_WAKE_MILLIS = 15_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        String packageName = intent == null
                ? ""
                : intent.getStringExtra(TargetCleanupScheduler.EXTRA_PACKAGE);
        String alarmValue = intent == null
                ? ""
                : intent.getStringExtra(TargetCleanupScheduler.EXTRA_ALARM_VALUE);
        wakeScreen(context);
        RunLog.i(context, "系统级目标清理闹钟触发 package=" + packageName
                + " value=" + alarmValue);
        boolean accepted = TargetCleanupAccessibilityService.requestCleanup(
                context,
                packageName,
                alarmValue
        );
        RunLog.i(context, accepted
                ? "目标清理请求已提交，等待进入应用信息页并点击结束运行"
                : "目标清理请求提交失败");
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreen(Context context) {
        PowerManager powerManager =
                (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (powerManager == null) {
            return;
        }
        PowerManager.WakeLock wakeLock = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP
                        | PowerManager.ON_AFTER_RELEASE,
                "AutoOpenApp:cleanup-screen"
        );
        wakeLock.acquire(SCREEN_WAKE_MILLIS);
    }
}
