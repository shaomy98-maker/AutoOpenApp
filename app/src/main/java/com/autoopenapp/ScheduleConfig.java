package com.autoopenapp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

final class ScheduleConfig {
    static final String EXTRA_ALARM_TIME = "alarm_time";
    static final String DEFAULT_PACKAGE_NAME = "com.ss.android.lark";
    static final String DEFAULT_ACTIVITY_NAME = ".main.app.MainActivity";
    private static final int MORNING_ALLOWED_START_MINUTES = 8 * 60 + 20;
    private static final int MORNING_START_MINUTES = 8 * 60 + 30;
    private static final int MORNING_END_MINUTES = 8 * 60 + 50;
    private static final int EVENING_ALLOWED_START_MINUTES = 18 * 60;
    private static final int EVENING_END_MINUTES = 22 * 60;
    private static final int STANDARD_WORKDAY_MINUTES = 9 * 60 + 30;
    private static final int MIN_OVERTIME_MINUTES = 108;
    private static final int MAX_OVERTIME_MINUTES = 120;
    private static final int EARLIEST_GENERATED_EVENING_MINUTES =
            MORNING_START_MINUTES + STANDARD_WORKDAY_MINUTES + MIN_OVERTIME_MINUTES;
    private static final int LATEST_GENERATED_EVENING_MINUTES =
            MORNING_END_MINUTES + STANDARD_WORKDAY_MINUTES + MAX_OVERTIME_MINUTES;

    final boolean enabled;
    final String packageName;
    final String activityName;
    final String deepLink;
    final boolean workdaysOnly;
    final ArrayList<String> fixedTimes;
    final ArrayList<String> times;
    final ArrayList<String> datedTimes;
    final ArrayList<OneShotTask> oneShotTasks;

    ScheduleConfig(boolean enabled, String packageName, String activityName, String deepLink, boolean workdaysOnly, List<String> times) {
        this(enabled, packageName, activityName, deepLink, workdaysOnly, new ArrayList<String>(), times, new ArrayList<String>());
    }

    ScheduleConfig(boolean enabled, String packageName, String activityName, String deepLink, boolean workdaysOnly, List<String> fixedTimes, List<String> times) {
        this(enabled, packageName, activityName, deepLink, workdaysOnly, fixedTimes, times, new ArrayList<String>());
    }

    ScheduleConfig(boolean enabled, String packageName, String activityName, String deepLink, boolean workdaysOnly, List<String> fixedTimes, List<String> times, List<String> datedTimes) {
        this(enabled, packageName, activityName, deepLink, workdaysOnly,
                fixedTimes, times, datedTimes, new ArrayList<OneShotTask>());
    }

    ScheduleConfig(boolean enabled, String packageName, String activityName, String deepLink,
                   boolean workdaysOnly, List<String> fixedTimes, List<String> times,
                   List<String> datedTimes, List<OneShotTask> oneShotTasks) {
        this.enabled = enabled;
        String cleanPackage = clean(packageName);
        String cleanActivity = clean(activityName);
        this.packageName = isEmpty(cleanPackage) ? DEFAULT_PACKAGE_NAME : cleanPackage;
        this.activityName = isEmpty(cleanActivity) ? DEFAULT_ACTIVITY_NAME : cleanActivity;
        this.deepLink = clean(deepLink);
        this.workdaysOnly = workdaysOnly;
        this.fixedTimes = cleanTimes(fixedTimes);
        this.times = cleanTimes(times);
        this.datedTimes = cleanDateTimes(datedTimes);
        this.oneShotTasks = cleanOneShotTasks(oneShotTasks);
    }

    static ScheduleConfig empty() {
        return new ScheduleConfig(true, DEFAULT_PACKAGE_NAME, DEFAULT_ACTIVITY_NAME, "", true, new ArrayList<String>());
    }

    boolean isRunnable() {
        return enabled && !isEmpty(packageName)
                && (!allTimes().isEmpty() || !datedTimes.isEmpty() || !oneShotTasks.isEmpty());
    }

    ArrayList<String> allTimes() {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        merged.addAll(fixedTimes);
        merged.addAll(times);
        ArrayList<String> values = new ArrayList<>(merged);
        Collections.sort(values);
        return values;
    }

    ScheduleConfig withGeneratedFixedTimesIfNeeded() {
        Random random = new Random();
        String morning = firstFixedTimeInRange(fixedTimes, MORNING_START_MINUTES, MORNING_END_MINUTES);
        if (isEmpty(morning)) {
            morning = randomMorningTime(random, Collections.<String>emptyList());
        }
        ArrayList<String> generated = singleFixedMorning(morning);
        if (generated.equals(fixedTimes)) {
            return this;
        }
        return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                generated, times, datedTimes, oneShotTasks);
    }

    ScheduleConfig withTodayEveningIfNeeded(Calendar now, Random random) {
        if (now == null || random == null || !isGeneratedWorkday(now)) {
            return this;
        }
        String morning = firstFixedTimeInRange(
                fixedTimes,
                MORNING_START_MINUTES,
                MORNING_END_MINUTES
        );
        if (isEmpty(morning)) {
            return this;
        }
        return withTodayEveningForCompletedMorningIfNeeded(morning, now, random);
    }

    ScheduleConfig withRegeneratedFixedTime(String completedTime) {
        return withRegeneratedFixedTime(completedTime, Calendar.getInstance(), new Random());
    }

    ScheduleConfig withRegeneratedFixedTime(String completedTime, Calendar now, Random random) {
        if (isEmpty(completedTime) || !fixedTimes.contains(completedTime)) {
            if (isValidDateTime(completedTime) && datedTimes.contains(completedTime)) {
                ArrayList<String> nextDatedTimes = new ArrayList<>(datedTimes);
                nextDatedTimes.remove(completedTime);
                return new ScheduleConfig(
                        enabled,
                        packageName,
                        activityName,
                        deepLink,
                        workdaysOnly,
                        singleFixedMorning(randomMorningTime(random, Collections.<String>emptyList())),
                        times,
                        nextDatedTimes,
                        oneShotTasks
                );
            }
            return this;
        }
        if (isMorningFixedTime(completedTime)) {
            return withTodayEveningForCompletedMorningIfNeeded(completedTime, now, random);
        }
        return this;
    }

    ScheduleConfig withTodayEveningForCompletedMorningIfNeeded(String completedMorning, Calendar now, Random random) {
        if (!isMorningFixedTime(completedMorning) || !isGeneratedWorkday(now)) {
            return this;
        }
        String datePrefix = formatDate(now);
        String existing = existingValidTodayEvening(completedMorning, now, datePrefix);
        if (!isEmpty(existing)) {
            ArrayList<String> stableDatedTimes = new ArrayList<>();
            for (String dateTime : datedTimes) {
                if (!dateTime.startsWith(datePrefix + " ")) {
                    stableDatedTimes.add(dateTime);
                }
            }
            stableDatedTimes.add(existing);
            Collections.sort(stableDatedTimes);
            if (stableDatedTimes.equals(datedTimes)) {
                return this;
            }
            return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                    fixedTimes, times, stableDatedTimes, oneShotTasks);
        }
        ArrayList<String> nextDatedTimes = new ArrayList<>();
        for (String dateTime : datedTimes) {
            if (!dateTime.startsWith(datePrefix + " ")) {
                nextDatedTimes.add(dateTime);
            }
        }
        String evening = randomTodayEveningDateTime(random, now, completedMorning);
        if (isEmpty(evening)) {
            return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                    fixedTimes, times, nextDatedTimes, oneShotTasks);
        }
        if (!nextDatedTimes.contains(evening)) {
            nextDatedTimes.add(evening);
        }
        Collections.sort(nextDatedTimes);
        return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                fixedTimes, times, nextDatedTimes, oneShotTasks);
    }

    ScheduleConfig withoutDatedTime(String completedTime) {
        if (!isValidDateTime(completedTime) || !datedTimes.contains(completedTime)) {
            return this;
        }
        ArrayList<String> nextDatedTimes = new ArrayList<>(datedTimes);
        nextDatedTimes.remove(completedTime);
        return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                fixedTimes, times, nextDatedTimes, oneShotTasks);
    }

    ScheduleConfig withoutOneShotTask(String alarmValue) {
        OneShotTask completed = findOneShotTask(alarmValue);
        if (completed == null) {
            return this;
        }
        ArrayList<OneShotTask> remaining = new ArrayList<>(oneShotTasks);
        remaining.remove(completed);
        return new ScheduleConfig(enabled, packageName, activityName, deepLink, workdaysOnly,
                fixedTimes, times, datedTimes, remaining);
    }

    OneShotTask findOneShotTask(String alarmValue) {
        for (OneShotTask task : oneShotTasks) {
            if (task.matchesAlarmValue(alarmValue)) {
                return task;
            }
        }
        return null;
    }

    int maxAttemptsFor(String alarmValue) {
        OneShotTask task = findOneShotTask(alarmValue);
        return task == null ? LaunchTracker.MAX_ATTEMPTS : task.maxAttempts;
    }

    String toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("enabled", enabled);
            object.put("packageName", packageName);
            object.put("activityName", activityName);
            object.put("deepLink", deepLink);
            object.put("workdaysOnly", workdaysOnly);
            JSONArray fixedArray = new JSONArray();
            for (String time : fixedTimes) {
                fixedArray.put(time);
            }
            object.put("fixedTimes", fixedArray);
            JSONArray array = new JSONArray();
            for (String time : times) {
                array.put(time);
            }
            object.put("times", array);
            JSONArray datedArray = new JSONArray();
            for (String dateTime : datedTimes) {
                datedArray.put(dateTime);
            }
            object.put("datedTimes", datedArray);
            JSONArray oneShotArray = new JSONArray();
            for (OneShotTask task : oneShotTasks) {
                oneShotArray.put(task.toJson());
            }
            object.put("oneShotTasks", oneShotArray);
        } catch (JSONException ignored) {
        }
        return object.toString();
    }

    static ScheduleConfig fromJson(String json) {
        if (isEmpty(json)) {
            return empty();
        }
        try {
            JSONObject object = new JSONObject(json);
            JSONArray array = object.optJSONArray("times");
            JSONArray fixedArray = object.optJSONArray("fixedTimes");
            JSONArray datedArray = object.optJSONArray("datedTimes");
            JSONArray oneShotArray = object.optJSONArray("oneShotTasks");
            ArrayList<String> times = new ArrayList<>();
            ArrayList<String> fixedTimes = new ArrayList<>();
            ArrayList<String> datedTimes = new ArrayList<>();
            ArrayList<OneShotTask> oneShotTasks = new ArrayList<>();
            if (fixedArray != null) {
                for (int i = 0; i < fixedArray.length(); i++) {
                    String value = fixedArray.optString(i);
                    if (isValidTime(value)) {
                        fixedTimes.add(value);
                    }
                }
            }
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    String value = array.optString(i);
                    if (isValidTime(value)) {
                        times.add(value);
                    }
                }
            }
            if (datedArray != null) {
                for (int i = 0; i < datedArray.length(); i++) {
                    String value = datedArray.optString(i);
                    if (isValidDateTime(value)) {
                        datedTimes.add(value);
                    }
                }
            }
            if (oneShotArray != null) {
                for (int i = 0; i < oneShotArray.length(); i++) {
                    OneShotTask task = OneShotTask.fromJson(oneShotArray.optJSONObject(i));
                    if (task != null) {
                        oneShotTasks.add(task);
                    }
                }
            }
            return new ScheduleConfig(
                    object.optBoolean("enabled", true),
                    object.optString("packageName", ""),
                    object.optString("activityName", ""),
                    object.optString("deepLink", ""),
                    object.optBoolean("workdaysOnly", true),
                    fixedTimes,
                    times,
                    datedTimes,
                    oneShotTasks
            );
        } catch (JSONException e) {
            return empty();
        }
    }

    static boolean isValidTime(String value) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) {
            return false;
        }
        int hour = Integer.parseInt(value.substring(0, 2));
        int minute = Integer.parseInt(value.substring(3, 5));
        return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
    }

    static boolean isValidDateTime(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")) {
            return false;
        }
        return parseDateTimeMillis(value) > 0;
    }

    static long parseDateTimeMillis(String value) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
            format.setLenient(false);
            Date date = format.parse(value);
            return date == null ? -1L : date.getTime();
        } catch (ParseException e) {
            return -1L;
        }
    }

    static boolean isAllowedTriggerTime(String value) {
        if (!isValidTime(value)) {
            return false;
        }
        int minutes = minutesOfDay(value);
        return (minutes >= MORNING_ALLOWED_START_MINUTES && minutes <= minutesOfDay("09:00"))
                || (minutes >= EVENING_ALLOWED_START_MINUTES && minutes <= EVENING_END_MINUTES);
    }

    static String allowedTimeDescription() {
        return "仅允许 08:20-09:00、18:00-22:00";
    }

    static String fixedTimeDescription() {
        return "自动联动：早上 08:30-08:50；下班按早间时间生成，折算加班 1.8-2.0 小时";
    }

    static int generatedOvertimeMinutes(String morning, String evening) {
        if (!isValidTime(morning) || !isValidTime(evening)) {
            return -1;
        }
        return minutesOfDay(evening) - minutesOfDay(morning) - STANDARD_WORKDAY_MINUTES;
    }

    static boolean isControlledOvertimePair(String morning, String evening) {
        int overtimeMinutes = generatedOvertimeMinutes(morning, evening);
        return overtimeMinutes >= MIN_OVERTIME_MINUTES
                && overtimeMinutes <= MAX_OVERTIME_MINUTES;
    }

    static String controlledEveningRange(String morning) {
        if (!isMorningFixedTime(morning)) {
            return "19:48-20:20";
        }
        int morningMinutes = minutesOfDay(morning);
        return formatMinutes(morningMinutes + STANDARD_WORKDAY_MINUTES + MIN_OVERTIME_MINUTES)
                + "-"
                + formatMinutes(morningMinutes + STANDARD_WORKDAY_MINUTES + MAX_OVERTIME_MINUTES);
    }

    private static int minutesOfDay(String value) {
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3, 5));
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean isEmpty(String value) {
        return value == null || value.length() == 0;
    }

    private static ArrayList<String> cleanTimes(List<String> values) {
        ArrayList<String> cleanValues = new ArrayList<>();
        if (values == null) {
            return cleanValues;
        }
        for (String value : values) {
            if (isValidTime(value) && !cleanValues.contains(value)) {
                cleanValues.add(value);
            }
        }
        Collections.sort(cleanValues);
        return cleanValues;
    }

    private static ArrayList<String> cleanDateTimes(List<String> values) {
        ArrayList<String> cleanValues = new ArrayList<>();
        if (values == null) {
            return cleanValues;
        }
        for (String value : values) {
            if (isValidDateTime(value) && !cleanValues.contains(value)) {
                cleanValues.add(value);
            }
        }
        Collections.sort(cleanValues);
        return cleanValues;
    }

    private static ArrayList<OneShotTask> cleanOneShotTasks(List<OneShotTask> values) {
        ArrayList<OneShotTask> cleanValues = new ArrayList<>();
        if (values == null) {
            return cleanValues;
        }
        for (OneShotTask task : values) {
            if (task == null || !task.isValid()) {
                continue;
            }
            boolean duplicate = false;
            for (OneShotTask existing : cleanValues) {
                if (existing.id.equals(task.id) || existing.dateTime.equals(task.dateTime)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                cleanValues.add(task);
            }
        }
        Collections.sort(cleanValues, (left, right) -> {
            int byTime = left.dateTime.compareTo(right.dateTime);
            return byTime != 0 ? byTime : left.id.compareTo(right.id);
        });
        return cleanValues;
    }

    private static String randomMorningTime(Random random, List<String> existing) {
        return randomTime(random, MORNING_START_MINUTES, MORNING_END_MINUTES, existing);
    }

    private static String randomTodayEveningDateTime(
            Random random,
            Calendar now,
            String completedMorning
    ) {
        int morningMinutes = minutesOfDay(completedMorning);
        int currentMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int earliestOvertime = Math.max(
                MIN_OVERTIME_MINUTES,
                currentMinutes + 1 - morningMinutes - STANDARD_WORKDAY_MINUTES
        );
        if (earliestOvertime > MAX_OVERTIME_MINUTES) {
            return "";
        }
        int overtimeRange = MAX_OVERTIME_MINUTES - earliestOvertime + 1;
        int overtimeMinutes = earliestOvertime + random.nextInt(overtimeRange);
        String time = formatMinutes(
                morningMinutes + STANDARD_WORKDAY_MINUTES + overtimeMinutes
        );
        return formatDate(now) + " " + time;
    }

    private String existingValidTodayEvening(
            String completedMorning,
            Calendar now,
            String datePrefix
    ) {
        for (String dateTime : datedTimes) {
            if (!dateTime.startsWith(datePrefix + " ")) {
                continue;
            }
            String time = dateTime.substring(11);
            if (isControlledOvertimePair(completedMorning, time)
                    && parseDateTimeMillis(dateTime) >= now.getTimeInMillis()) {
                return dateTime;
            }
        }
        return "";
    }

    static boolean isGeneratedEveningDateTime(String value, Calendar day) {
        if (day == null || !isValidDateTime(value) || !isGeneratedWorkday(day)) {
            return false;
        }
        int minutes = minutesOfDay(value.substring(11));
        return value.startsWith(formatDate(day) + " ")
                && minutes >= EARLIEST_GENERATED_EVENING_MINUTES
                && minutes <= LATEST_GENERATED_EVENING_MINUTES;
    }

    private static boolean isGeneratedWorkday(Calendar calendar) {
        int day = calendar.get(Calendar.DAY_OF_WEEK);
        return day >= Calendar.MONDAY && day <= Calendar.FRIDAY;
    }

    private static ArrayList<String> singleFixedMorning(String morning) {
        ArrayList<String> values = new ArrayList<>();
        values.add(morning);
        return values;
    }

    private static String formatDate(Calendar calendar) {
        return String.format(
                Locale.US,
                "%04d-%02d-%02d",
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH)
        );
    }

    private static String randomTime(Random random, int startMinutes, int endMinutes, List<String> existing) {
        int range = endMinutes - startMinutes + 1;
        for (int i = 0; i < range * 2; i++) {
            String value = formatMinutes(startMinutes + random.nextInt(range));
            if (!existing.contains(value)) {
                return value;
            }
        }
        return formatMinutes(startMinutes + random.nextInt(range));
    }

    private static String firstFixedTimeInRange(List<String> values, int startMinutes, int endMinutes) {
        for (String value : values) {
            if (!isValidTime(value)) {
                continue;
            }
            int minutes = minutesOfDay(value);
            if (minutes >= startMinutes && minutes <= endMinutes) {
                return value;
            }
        }
        return "";
    }

    private static boolean isMorningFixedTime(String value) {
        if (!isValidTime(value)) {
            return false;
        }
        int minutes = minutesOfDay(value);
        return minutes >= MORNING_START_MINUTES && minutes <= MORNING_END_MINUTES;
    }

    private static boolean isEveningFixedTime(String value) {
        if (!isValidTime(value)) {
            return false;
        }
        int minutes = minutesOfDay(value);
        return minutes >= EVENING_ALLOWED_START_MINUTES && minutes <= EVENING_END_MINUTES;
    }

    private static String formatMinutes(int minutes) {
        return String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }
}
