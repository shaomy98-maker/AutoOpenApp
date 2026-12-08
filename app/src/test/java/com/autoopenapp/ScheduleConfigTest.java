package com.autoopenapp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Random;

import org.junit.Test;

public class ScheduleConfigTest {
    @Test
    public void allowedDailyWindows_includeOnlyConfiguredRanges() {
        assertTrue(ScheduleConfig.isAllowedTriggerTime("08:20"));
        assertTrue(ScheduleConfig.isAllowedTriggerTime("09:00"));
        assertTrue(ScheduleConfig.isAllowedTriggerTime("18:00"));
        assertTrue(ScheduleConfig.isAllowedTriggerTime("22:00"));

        assertFalse(ScheduleConfig.isAllowedTriggerTime("08:19"));
        assertFalse(ScheduleConfig.isAllowedTriggerTime("09:01"));
        assertFalse(ScheduleConfig.isAllowedTriggerTime("17:59"));
        assertFalse(ScheduleConfig.isAllowedTriggerTime("22:01"));
        assertFalse(ScheduleConfig.isAllowedTriggerTime("24:00"));
    }

    @Test
    public void datedTimeParsing_isStrict() {
        assertTrue(ScheduleConfig.isValidDateTime("2028-02-29 08:30"));

        assertFalse(ScheduleConfig.isValidDateTime("2026-02-29 08:30"));
        assertFalse(ScheduleConfig.isValidDateTime("2026-13-01 08:30"));
        assertFalse(ScheduleConfig.isValidDateTime("2026-08-14 24:00"));
        assertFalse(ScheduleConfig.isValidDateTime("2026/08/14 08:30"));
    }

    @Test
    public void fixedRandomTimes_dropLegacyDailyEveningTime() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Arrays.asList("08:50", "18:10"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withGeneratedFixedTimesIfNeeded();

        assertEquals(Collections.singletonList("08:50"), updated.fixedTimes);
    }

    @Test
    public void fixedRandomTimes_keepTodayEveningAfterMorningSuccess() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime("08:43");

        assertEquals(Collections.singletonList("08:43"), updated.fixedTimes);
    }

    @Test
    public void completedMorning_createsEveningWithControlledOvertime() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 19, 9, 0),
                new Random(0)
        );

        assertEquals(1, updated.datedTimes.size());
        assertTrue(updated.datedTimes.get(0).startsWith("2026-08-19 "));
        String time = updated.datedTimes.get(0).substring(11);
        assertTrue(ScheduleConfig.isControlledOvertimePair("08:43", time));
        assertTrue(ScheduleConfig.generatedOvertimeMinutes("08:43", time) >= 108);
        assertTrue(ScheduleConfig.generatedOvertimeMinutes("08:43", time) <= 120);
    }

    @Test
    public void completedMorning_maximumOvertimeIsExactlyTwoHours() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 19, 9, 0),
                maxRandom()
        );

        String time = updated.datedTimes.get(0).substring(11);
        assertEquals("20:13", time);
        assertEquals(120, ScheduleConfig.generatedOvertimeMinutes("08:43", time));
    }

    @Test
    public void completedMorning_minimumOvertimeIsExactlyOnePointEightHours() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 19, 9, 0),
                minRandom()
        );

        String time = updated.datedTimes.get(0).substring(11);
        assertEquals("20:01", time);
        assertEquals(108, ScheduleConfig.generatedOvertimeMinutes("08:43", time));
    }

    @Test
    public void completedMorning_keepsExistingValidTodayEveningStable() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.singletonList("2026-08-19 20:05")
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 19, 9, 0),
                maxRandom()
        );

        assertEquals(Collections.singletonList("2026-08-19 20:05"), updated.datedTimes);
    }

    @Test
    public void completedMorning_replacesExistingEveningOutsideOvertimeRange() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.singletonList("2026-08-19 21:41")
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 19, 9, 0),
                maxRandom()
        );

        assertEquals(Collections.singletonList("2026-08-19 20:13"), updated.datedTimes);
    }

    @Test
    public void fiveWorkdayAverageAlwaysStaysInsideTargetRange() {
        String[] mornings = {"08:30", "08:35", "08:40", "08:45", "08:50"};
        int totalOvertimeMinutes = 0;
        for (int index = 0; index < mornings.length; index++) {
            String morning = mornings[index];
            ScheduleConfig config = new ScheduleConfig(
                    true,
                    ScheduleConfig.DEFAULT_PACKAGE_NAME,
                    ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                    "",
                    true,
                    Collections.singletonList(morning),
                    Collections.<String>emptyList()
            );

            ScheduleConfig updated = config.withRegeneratedFixedTime(
                    morning,
                    calendar(2026, Calendar.AUGUST, 17 + index, 9, 0),
                    new Random(index)
            );

            String evening = updated.datedTimes.get(0).substring(11);
            int overtimeMinutes = ScheduleConfig.generatedOvertimeMinutes(morning, evening);
            assertTrue(overtimeMinutes >= 108);
            assertTrue(overtimeMinutes <= 120);
            totalOvertimeMinutes += overtimeMinutes;
        }
        double weeklyAverageHours = totalOvertimeMinutes / 5.0 / 60.0;
        assertTrue(weeklyAverageHours >= 1.8);
        assertTrue(weeklyAverageHours <= 2.0);
    }

    @Test
    public void recoveryAfterMissedMorning_createsTodayEveningWithoutMorningSuccess() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withTodayEveningIfNeeded(
                calendar(2026, Calendar.AUGUST, 17, 9, 6),
                maxRandom()
        );

        assertEquals(Collections.singletonList("2026-08-17 20:13"), updated.datedTimes);
    }

    @Test
    public void firstLoadOnWeekend_doesNotCreateEveningTask() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withTodayEveningIfNeeded(
                calendar(2026, Calendar.AUGUST, 22, 16, 0),
                maxRandom()
        );

        assertTrue(updated.datedTimes.isEmpty());
    }

    @Test
    public void firstLoadAfterEveningWindow_doesNotCreateExpiredTask() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withTodayEveningIfNeeded(
                calendar(2026, Calendar.AUGUST, 17, 21, 1),
                maxRandom()
        );

        assertTrue(updated.datedTimes.isEmpty());
    }

    @Test
    public void firstLoadNearEveningDeadline_onlyCreatesFutureControlledTime() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList()
        );

        ScheduleConfig updated = config.withTodayEveningIfNeeded(
                calendar(2026, Calendar.AUGUST, 17, 20, 10),
                minRandom()
        );

        assertEquals(Collections.singletonList("2026-08-17 20:11"), updated.datedTimes);
        assertTrue(ScheduleConfig.isControlledOvertimePair("08:43", "20:11"));
    }

    @Test
    public void completedDatedEvening_regeneratesOnlyNextMorning() {
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.singletonList("2026-08-19 19:45")
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "2026-08-19 19:45",
                calendar(2026, Calendar.AUGUST, 19, 20, 0),
                new Random(0)
        );

        assertTrue(updated.datedTimes.isEmpty());
        assertEquals(1, updated.fixedTimes.size());
        assertTrue(minutesOfDay(updated.fixedTimes.get(0)) >= minutesOfDay("08:30"));
        assertTrue(minutesOfDay(updated.fixedTimes.get(0)) <= minutesOfDay("08:50"));
    }

    @Test
    public void oneShotTask_keepsDateAndAttemptCount() {
        OneShotTask task = new OneShotTask("test-task", "2026-08-28 18:30", 3);
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.singletonList(task)
        );

        assertEquals(1, config.oneShotTasks.size());
        assertEquals("2026-08-28 18:30", config.oneShotTasks.get(0).dateTime);
        assertEquals(3, config.oneShotTasks.get(0).maxAttempts);
        assertEquals("oneshot:test-task", config.oneShotTasks.get(0).alarmValue());
    }

    @Test
    public void oneShotTask_invalidAttemptCountIsDropped() {
        OneShotTask invalid = new OneShotTask("invalid-task", "2026-08-28 18:30", 4);
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.singletonList(invalid)
        );

        assertTrue(config.oneShotTasks.isEmpty());
    }

    @Test
    public void oneShotTask_successRemovesOnlyMatchingTask() {
        OneShotTask completed = new OneShotTask("completed", "2026-08-28 18:30", 2);
        OneShotTask future = new OneShotTask("future", "2026-08-29 18:30", 3);
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Arrays.asList(completed, future)
        );

        ScheduleConfig updated = config.withoutOneShotTask(completed.alarmValue());

        assertEquals(1, updated.oneShotTasks.size());
        assertEquals("future", updated.oneShotTasks.get(0).id);
        assertEquals(3, updated.maxAttemptsFor(future.alarmValue()));
        assertEquals(LaunchTracker.MAX_ATTEMPTS, updated.maxAttemptsFor("08:43"));
    }

    @Test
    public void fixedTimeRegenerationPreservesOneShotTasks() {
        OneShotTask task = new OneShotTask("preserved", "2026-08-28 18:30", 2);
        ScheduleConfig config = new ScheduleConfig(
                true,
                ScheduleConfig.DEFAULT_PACKAGE_NAME,
                ScheduleConfig.DEFAULT_ACTIVITY_NAME,
                "",
                true,
                Collections.singletonList("08:43"),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.singletonList(task)
        );

        ScheduleConfig updated = config.withRegeneratedFixedTime(
                "08:43",
                calendar(2026, Calendar.AUGUST, 28, 9, 0),
                new Random(0)
        );

        assertEquals(1, updated.oneShotTasks.size());
        assertEquals("preserved", updated.oneShotTasks.get(0).id);
    }

    private static int minutesOfDay(String value) {
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3, 5));
    }

    private static Calendar calendar(int year, int month, int day, int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(year, month, day, hour, minute, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar;
    }

    private static Random maxRandom() {
        return new Random() {
            @Override
            public int nextInt(int bound) {
                return bound - 1;
            }
        };
    }

    private static Random minRandom() {
        return new Random() {
            @Override
            public int nextInt(int bound) {
                return 0;
            }
        };
    }
}
