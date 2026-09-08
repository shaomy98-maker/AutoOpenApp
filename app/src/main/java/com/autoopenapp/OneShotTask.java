package com.autoopenapp;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

final class OneShotTask {
    private static final String ALARM_PREFIX = "oneshot:";
    static final int MIN_ATTEMPTS = 1;
    static final int MAX_ATTEMPTS = 3;

    final String id;
    final String dateTime;
    final int maxAttempts;

    OneShotTask(String id, String dateTime, int maxAttempts) {
        this.id = id == null ? "" : id.trim();
        this.dateTime = dateTime == null ? "" : dateTime.trim();
        this.maxAttempts = maxAttempts;
    }

    static OneShotTask create(String dateTime, int maxAttempts) {
        return new OneShotTask(UUID.randomUUID().toString(), dateTime, maxAttempts);
    }

    boolean isValid() {
        return !id.isEmpty()
                && ScheduleConfig.isValidDateTime(dateTime)
                && maxAttempts >= MIN_ATTEMPTS
                && maxAttempts <= MAX_ATTEMPTS;
    }

    String alarmValue() {
        return ALARM_PREFIX + id;
    }

    boolean matchesAlarmValue(String value) {
        return alarmValue().equals(value);
    }

    static boolean isAlarmValue(String value) {
        return value != null && value.startsWith(ALARM_PREFIX)
                && value.length() > ALARM_PREFIX.length();
    }

    JSONObject toJson() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("id", id);
        object.put("dateTime", dateTime);
        object.put("maxAttempts", maxAttempts);
        return object;
    }

    static OneShotTask fromJson(JSONObject object) {
        if (object == null) {
            return null;
        }
        OneShotTask task = new OneShotTask(
                object.optString("id", ""),
                object.optString("dateTime", ""),
                object.optInt("maxAttempts", MIN_ATTEMPTS)
        );
        return task.isValid() ? task : null;
    }
}
