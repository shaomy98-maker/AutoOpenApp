package com.autoopenapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        boolean isRetry = intent != null && intent.getBooleanExtra(AlarmScheduler.EXTRA_RETRY, false);
        int attempt = intent == null ? 0 : intent.getIntExtra(AlarmScheduler.EXTRA_ATTEMPT, 0);
        String alarmTime = intent == null ? "" : intent.getStringExtra(ScheduleConfig.EXTRA_ALARM_TIME);
        AlarmScheduler.onAlarmTriggered(context, alarmTime, isRetry);
        RunLog.i(context, "AlarmReceiver 收到" + (isRetry ? "补偿重试" : "闹钟") + "广播 attempt=" + attempt + " value=" + alarmTime);

        if (!ScheduleConfig.isValidTime(alarmTime)
                && !ScheduleConfig.isValidDateTime(alarmTime)
                && !OneShotTask.isAlarmValue(alarmTime)) {
            RunLog.i(context, "忽略缺少有效任务值的闹钟广播 value=" + alarmTime);
            if (!isRetry) {
                AlarmScheduler.reschedule(context);
            }
            return;
        }

        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wakeLock = null;
        if (powerManager == null) {
            RunLog.i(context, "闹钟触发但 PowerManager 不可用，继续执行但无法持有唤醒锁");
        } else {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "AutoOpenApp:alarm"
            );
            wakeLock.acquire(30_000L);
            wakeScreenImmediately(context, powerManager);
        }
        try {
            if (isRetry && LaunchTracker.recentlySucceeded(context, alarmTime)) {
                RunLog.i(context, "目标已成功打开，停止补偿重试 value=" + alarmTime);
                TargetLauncher.confirmObservedSuccess(context, alarmTime);
                return;
            }

            ScheduleConfig config = ScheduleStore.load(context);
            if (!config.isRunnable()) {
                RunLog.i(context, "闹钟触发但配置无效，enabled=" + config.enabled + ", package=" + config.packageName + ", times=" + config.times);
                AlarmScheduler.reschedule(context);
                KeepAliveService.sync(context);
                return;
            }

            OneShotTask oneShotTask = config.findOneShotTask(alarmTime);
            if (OneShotTask.isAlarmValue(alarmTime) && oneShotTask == null) {
                RunLog.i(context, "单次任务已删除或完成，忽略残留闹钟 value=" + alarmTime);
                AlarmScheduler.cancelRetry(context, alarmTime);
                AlarmScheduler.reschedule(context);
                return;
            }

            if (isRetry && ForegroundAppVerifier.canVerify(context)
                    && LaunchTracker.targetObservedAfterDispatch(context, alarmTime, config.packageName)) {
                RunLog.i(context, "已确认目标应用进入前台，停止补偿重试 value=" + alarmTime);
                TargetLauncher.confirmObservedSuccess(context, alarmTime);
                return;
            }

            int maxAttempts = config.maxAttemptsFor(alarmTime);
            if (isRetry && attempt >= maxAttempts) {
                RunLog.i(context, "最终前台验证未确认成功，且已达最大尝试次数 "
                        + maxAttempts + "，停止补拉 value=" + alarmTime);
                return;
            }

            // 时间窗/工作日限制只对主触发生效；补偿重试是对已合法触发的补拉，不再二次校验
            if (!isRetry) {
                boolean bypassTimeLimits = AlarmScheduler.shouldBypassTimeLimits(alarmTime);
                if (!bypassTimeLimits && !AlarmScheduler.shouldRunToday(config)) {
                    RunLog.i(context, "今天是周末，已跳过拉起任务");
                    AlarmScheduler.reschedule(context);
                    return;
                }
                if (!bypassTimeLimits && !AlarmScheduler.shouldRunNow()) {
                    RunLog.i(context, "当前时间不在允许时间段，已跳过拉起任务：" + ScheduleConfig.allowedTimeDescription());
                    AlarmScheduler.reschedule(context);
                    return;
                }
            }

            RunLog.i(context, "闹钟配置有效，准备拉起目标，alarmTime=" + alarmTime
                    + ", maxAttempts=" + config.maxAttemptsFor(alarmTime)
                    + ", times=" + config.allTimes() + ", datedTimes=" + config.datedTimes);
            KeepAliveService.start(context);
            TargetLauncher.fireLaunch(context, alarmTime);

            // Some devices cannot verify the foreground app. In that path a successfully
            // accepted launch is completed synchronously, so do not recreate a retry that
            // finishSuccessfulAlarm has just cancelled.
            if (LaunchTracker.recentlySucceeded(context, alarmTime)) {
                RunLog.i(context, "本次拉起已确认成功，不再安排补偿重试 value=" + alarmTime);
                AlarmScheduler.cancelRetry(context, alarmTime);
                return;
            }

            if (!isRetry) {
                AlarmScheduler.reschedule(context);
            }

            int nextAttempt = attempt + 1;
            if (nextAttempt <= maxAttempts) {
                AlarmScheduler.scheduleRetry(context, alarmTime, nextAttempt);
            } else {
                RunLog.i(context, "已达本任务最大尝试次数 " + maxAttempts
                        + "，停止补拉 value=" + alarmTime);
            }
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreenImmediately(Context context, PowerManager powerManager) {
        try {
            PowerManager.WakeLock screenWakeLock = powerManager.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "AutoOpenApp:alarm-screen"
            );
            screenWakeLock.setReferenceCounted(false);
            screenWakeLock.acquire(15_000L);
            RunLog.i(context, "闹钟广播已直接申请亮屏 15 秒");
        } catch (Exception e) {
            RunLog.e(context, "闹钟广播直接亮屏失败", e);
        }
    }
}
