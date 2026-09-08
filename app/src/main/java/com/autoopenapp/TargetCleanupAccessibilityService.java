package com.autoopenapp;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;
import java.util.Locale;

public class TargetCleanupAccessibilityService extends AccessibilityService {
    private static final String ANDROID_SETTINGS_PACKAGE = "com.android.settings";
    private static final String MIUI_SECURITY_CENTER_PACKAGE = "com.miui.securitycenter";
    private static final String PREFS = "target_cleanup_accessibility";
    private static final String KEY_PACKAGE = "pending_package";
    private static final String KEY_ALARM = "pending_alarm";
    private static final String KEY_CREATED_AT = "pending_created_at";
    private static final long REQUEST_TTL_MILLIS = 5 * 60_000L;
    private static final long UI_RETRY_DELAY_MILLIS = 350L;
    private static final int MAX_UI_ATTEMPTS = 24;

    private static final int PHASE_IDLE = 0;
    private static final int PHASE_WAIT_APP_DETAILS = 1;
    private static final int PHASE_WAIT_CONFIRMATION = 2;
    private static final int PHASE_VERIFY_STOPPED = 3;
    private static final int PHASE_WAIT_RECENTS = 4;

    private static volatile TargetCleanupAccessibilityService activeService;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable stepRunnable = this::runCurrentStep;
    private CleanupRequest currentRequest;
    private int phase = PHASE_IDLE;
    private int attempts;

    static boolean isConnected() {
        return activeService != null;
    }

    static boolean requestCleanup(Context context, String packageName, String alarmValue) {
        String targetPackage = packageName == null ? "" : packageName.trim();
        if (TextUtils.isEmpty(targetPackage) || targetPackage.equals(context.getPackageName())) {
            RunLog.i(context, "无障碍清理已跳过，目标包名无效或为当前应用 package=" + targetPackage);
            return false;
        }
        preferences(context).edit()
                .putString(KEY_PACKAGE, targetPackage)
                .putString(KEY_ALARM, alarmValue == null ? "" : alarmValue)
                .putLong(KEY_CREATED_AT, System.currentTimeMillis())
                .apply();

        boolean accessibilityReady = PermissionUtil.hasAccessibilityAccess(context);
        TargetCleanupAccessibilityService service = activeService;
        if (accessibilityReady && service != null) {
            service.handler.post(service::consumePendingRequest);
            return true;
        }

        if (accessibilityReady) {
            RunLog.i(context, "无障碍服务正在等待系统连接，已保存目标清理请求 package=" + targetPackage);
        } else if (PermissionUtil.hasAccessibilityShortcutConfigured(context)) {
            RunLog.i(context, "当前仅设置了音量键无障碍快捷方式，自动清理服务并未开启；"
                    + "先进入目标应用信息页并保留请求 package=" + targetPackage);
        } else {
            RunLog.i(context, "无障碍自动操作未连接，先进入目标应用信息页并保留清理请求 package="
                    + targetPackage);
        }
        if (launchTargetAppDetails(context, targetPackage)) {
            RunLog.i(context, accessibilityReady
                    ? "已进入目标应用信息页，等待无障碍服务连接后自动点击"
                    : "已进入目标应用信息页；无障碍恢复连接后将继续自动点击");
            return true;
        }
        RunLog.i(context, "目标应用信息页打开失败 package=" + targetPackage);
        return false;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        activeService = this;
        RunLog.i(this, "无障碍自动操作服务已连接");
        handler.post(this::consumePendingRequest);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (currentRequest == null) {
            consumePendingRequest();
            return;
        }
        handler.removeCallbacks(stepRunnable);
        handler.postDelayed(stepRunnable, 180L);
    }

    @Override
    public void onInterrupt() {
        RunLog.i(this, "无障碍自动操作服务被系统中断");
    }

    @Override
    public void onDestroy() {
        if (activeService == this) {
            activeService = null;
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void consumePendingRequest() {
        if (currentRequest != null) {
            return;
        }
        SharedPreferences preferences = preferences(this);
        String packageName = preferences.getString(KEY_PACKAGE, "");
        long createdAt = preferences.getLong(KEY_CREATED_AT, 0L);
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        if (createdAt <= 0L || System.currentTimeMillis() - createdAt > REQUEST_TTL_MILLIS) {
            clearPendingRequest();
            RunLog.i(this, "无障碍清理请求已过期，已丢弃 package=" + packageName);
            return;
        }
        currentRequest = new CleanupRequest(
                packageName,
                preferences.getString(KEY_ALARM, ""),
                applicationLabel(packageName)
        );
        phase = PHASE_WAIT_APP_DETAILS;
        attempts = 0;
        RunLog.i(this, "开始通过无障碍强行停止目标应用 package=" + packageName);
        openTargetAppDetails();
    }

    private void openTargetAppDetails() {
        if (launchTargetAppDetails(this, currentRequest.packageName)) {
            scheduleStep(800L);
            return;
        }
        RunLog.i(this, "打开目标应用信息页失败，准备清理最近任务 package="
                + currentRequest.packageName);
        beginRecentsFallback();
    }

    private static boolean launchTargetAppDetails(Context context, String packageName) {
        try {
            Intent intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + packageName)
            );
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            RunLog.e(context, "打开目标应用信息页异常 package=" + packageName, e);
            return false;
        }
    }

    private void runCurrentStep() {
        if (currentRequest == null) {
            return;
        }
        switch (phase) {
            case PHASE_WAIT_APP_DETAILS:
                clickForceStop();
                break;
            case PHASE_WAIT_CONFIRMATION:
                confirmForceStop();
                break;
            case PHASE_VERIFY_STOPPED:
                verifyForceStopped();
                break;
            case PHASE_WAIT_RECENTS:
                clickClearAllRecents();
                break;
            default:
                break;
        }
    }

    private void clickForceStop() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (!isExpectedAppDetails(root)) {
            retryOrFallback("等待目标应用信息页超时");
            return;
        }

        AccessibilityNodeInfo button = findForceStopNode(root);
        if (button == null) {
            retryOrFallback("未找到强行停止按钮");
            return;
        }
        if (!isActionEnabled(button)) {
            RunLog.i(this, "目标应用已经处于停止状态 package=" + currentRequest.packageName);
            completeCleanup(true, "目标应用已停止");
            return;
        }
        if (!clickNodeOrParent(button)) {
            retryOrFallback("强行停止按钮点击失败");
            return;
        }
        RunLog.i(this, "已点击结束运行/强行停止按钮 package=" + currentRequest.packageName);
        phase = PHASE_WAIT_CONFIRMATION;
        attempts = 0;
        scheduleStep(UI_RETRY_DELAY_MILLIS);
    }

    private void confirmForceStop() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        AccessibilityNodeInfo confirm = firstExactText(root, "确定", "确认", "强行停止", "强制停止", "OK");
        if (confirm == null || !confirm.isEnabled()) {
            retryOrFallback("等待强行停止确认框超时");
            return;
        }
        String viewId = confirm.getViewIdResourceName();
        if (!"android:id/button1".equals(viewId) && !hasDialogAncestor(confirm)) {
            retryOrFallback("尚未显示强行停止确认按钮");
            return;
        }
        if (!clickNodeOrParent(confirm)) {
            retryOrFallback("强行停止确认按钮点击失败");
            return;
        }
        RunLog.i(this, "已点击结束运行确认按钮 package=" + currentRequest.packageName);
        phase = PHASE_VERIFY_STOPPED;
        attempts = 0;
        scheduleStep(650L);
    }

    private void verifyForceStopped() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (isExpectedAppDetails(root)) {
            AccessibilityNodeInfo button = findForceStopNode(root);
            if (button != null && !isActionEnabled(button)) {
                completeCleanup(true, "已强行停止目标应用");
                return;
            }
        }
        attempts++;
        if (attempts >= 5) {
            // 确认点击已被系统接受，即使厂商设置页没有及时刷新，也不重复点击。
            completeCleanup(true, "已确认强行停止目标应用");
            return;
        }
        scheduleStep(UI_RETRY_DELAY_MILLIS);
    }

    private void beginRecentsFallback() {
        phase = PHASE_WAIT_RECENTS;
        attempts = 0;
        boolean opened = performGlobalAction(GLOBAL_ACTION_RECENTS);
        RunLog.i(this, opened
                ? "强行停止流程未完成，已打开最近任务准备全部清理"
                : "系统拒绝打开最近任务，无法执行清理兜底");
        if (!opened) {
            completeCleanup(false, "无法打开最近任务");
            return;
        }
        scheduleStep(800L);
    }

    private void clickClearAllRecents() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        AccessibilityNodeInfo clear = findClearAllNode(root);
        if (clear != null && clear.isEnabled() && clickNodeOrParent(clear)) {
            RunLog.i(this, "已通过无障碍点击全部清理最近任务");
            completeCleanup(true, "已清理全部最近任务");
            return;
        }
        attempts++;
        if (attempts >= MAX_UI_ATTEMPTS) {
            completeCleanup(false, "未找到最近任务全部清理按钮");
            return;
        }
        scheduleStep(UI_RETRY_DELAY_MILLIS);
    }

    private void retryOrFallback(String reason) {
        attempts++;
        if (attempts >= MAX_UI_ATTEMPTS) {
            RunLog.i(this, reason + "，改用最近任务全部清理");
            beginRecentsFallback();
            return;
        }
        scheduleStep(UI_RETRY_DELAY_MILLIS);
    }

    private void completeCleanup(boolean success, String message) {
        if (currentRequest != null) {
            RunLog.i(this, message + " package=" + currentRequest.packageName
                    + " value=" + currentRequest.alarmValue);
        }
        clearPendingRequest();
        currentRequest = null;
        phase = PHASE_IDLE;
        attempts = 0;
        handler.removeCallbacks(stepRunnable);
        handler.postDelayed(() -> {
            boolean home = performGlobalAction(GLOBAL_ACTION_HOME);
            RunLog.i(this, home
                    ? "目标清理后已返回桌面"
                    : "目标清理后返回桌面失败 success=" + success);
        }, 250L);
    }

    private boolean isExpectedAppDetails(AccessibilityNodeInfo root) {
        if (root == null || currentRequest == null) {
            return false;
        }
        CharSequence packageName = root.getPackageName();
        if (packageName == null
                || (!ANDROID_SETTINGS_PACKAGE.contentEquals(packageName)
                && !MIUI_SECURITY_CENTER_PACKAGE.contentEquals(packageName))) {
            return false;
        }
        AccessibilityNodeInfo title = firstByViewId(root,
                "com.android.settings:id/entity_header_title");
        if (title == null) {
            title = firstByViewId(root,
                    "com.miui.securitycenter:id/app_manager_details_applabel");
        }
        if (title != null && title.getText() != null
                && currentRequest.applicationLabel.equals(title.getText().toString().trim())) {
            return true;
        }

        // MIUI may restore the previous scroll position and omit the app label from the active
        // node tree. The page was opened by this service for the requested package, so its fixed
        // action-bar title plus the force-stop action safely identifies the expected details page.
        if (MIUI_SECURITY_CENTER_PACKAGE.contentEquals(packageName)) {
            AccessibilityNodeInfo pageTitle = firstByViewId(root, "miui:id/action_bar_title");
            return pageTitle != null
                    && pageTitle.getText() != null
                    && ("应用信息".contentEquals(pageTitle.getText())
                    || "App info".equalsIgnoreCase(pageTitle.getText().toString().trim()))
                    && findForceStopNode(root) != null;
        }
        return false;
    }

    private AccessibilityNodeInfo findForceStopNode(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo button = firstByViewId(root, "com.android.settings:id/button3");
        return button != null
                ? button
                : firstExactText(root, "强行停止", "强制停止", "结束运行", "Force stop");
    }

    private boolean isActionEnabled(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; current != null && depth < 5; depth++) {
            if (current.isClickable()) {
                return current.isEnabled();
            }
            current = current.getParent();
        }
        return node != null && node.isEnabled();
    }

    private AccessibilityNodeInfo findClearAllNode(AccessibilityNodeInfo root) {
        if (root == null) {
            return null;
        }
        AccessibilityNodeInfo known = firstByViewId(root, "com.freeme.launcher:id/action_clear_all");
        if (known != null) {
            return known;
        }
        AccessibilityNodeInfo byText = firstExactText(
                root,
                "全部清除",
                "清除全部",
                "全部关闭",
                "一键清理",
                "Clear all"
        );
        if (byText != null) {
            return byText;
        }
        return findNodeByIdSuffix(root, "action_clear_all", "clear_all", "dismiss_all");
    }

    private AccessibilityNodeInfo findNodeByIdSuffix(AccessibilityNodeInfo node, String... suffixes) {
        if (node == null) {
            return null;
        }
        String viewId = node.getViewIdResourceName();
        if (viewId != null) {
            String lower = viewId.toLowerCase(Locale.US);
            for (String suffix : suffixes) {
                if (lower.endsWith(suffix.toLowerCase(Locale.US))) {
                    return node;
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = findNodeByIdSuffix(node.getChild(i), suffixes);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private AccessibilityNodeInfo firstByViewId(AccessibilityNodeInfo root, String viewId) {
        if (root == null) {
            return null;
        }
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(viewId);
        return nodes == null || nodes.isEmpty() ? null : nodes.get(0);
    }

    private AccessibilityNodeInfo firstExactText(AccessibilityNodeInfo root, String... values) {
        if (root == null) {
            return null;
        }
        for (String value : values) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(value);
            if (nodes == null) {
                continue;
            }
            for (AccessibilityNodeInfo node : nodes) {
                CharSequence text = node.getText();
                if (text != null && value.equalsIgnoreCase(text.toString().trim())) {
                    return node;
                }
            }
        }
        return null;
    }

    private boolean clickNodeOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; current != null && depth < 5; depth++) {
            if (current.isClickable() && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    private boolean hasDialogAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; current != null && depth < 8; depth++) {
            CharSequence className = current.getClassName();
            if (className != null && className.toString().contains("Dialog")) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    private void scheduleStep(long delayMillis) {
        handler.removeCallbacks(stepRunnable);
        handler.postDelayed(stepRunnable, delayMillis);
    }

    private String applicationLabel(String packageName) {
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(packageName, 0);
            CharSequence label = getPackageManager().getApplicationLabel(info);
            if (label != null && label.length() > 0) {
                return label.toString().trim();
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return packageName;
    }

    private void clearPendingRequest() {
        preferences(this).edit().clear().apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static final class CleanupRequest {
        final String packageName;
        final String alarmValue;
        final String applicationLabel;

        CleanupRequest(String packageName, String alarmValue, String applicationLabel) {
            this.packageName = packageName;
            this.alarmValue = alarmValue;
            this.applicationLabel = applicationLabel;
        }
    }
}
