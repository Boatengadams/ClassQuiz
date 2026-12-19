package com.quiz.analytics;

import java.util.List;

/** B42 responses: counts and timings only; never an analytics ID. */
public final class HealthDtos {

    /** Accounts behind a group below this are hidden. */
    static final int MIN_ACCOUNTS = 5;

    private HealthDtos() {
    }

    public record Count(Long value, boolean fewerThan5) {
        /** Zero is shown (it says nothing about anyone); 1–4 accounts are hidden. */
        static Count of(long value, long accounts) {
            return accounts > 0 && accounts < MIN_ACCOUNTS ? new Count(null, true) : new Count(value, false);
        }
    }

    public record Metric(String key, Double today, Double usual, boolean outOfLine, boolean fewerThan5) {
    }

    public record Overview(String date, List<Metric> metrics, int activeAlerts) {
    }

    public record FunnelStep(String event, Count accounts, Double dropOffPercent) {
    }

    public record Funnel(String name, List<FunnelStep> steps) {
    }

    public record Funnels(String from, String to, List<Funnel> funnels) {
    }

    public record Day(String day, Count events) {
    }

    public record Difficulty(String event, String code, String screen, Count events, Count accounts, List<Day> trend) {
    }

    public record Difficulties(String from, String to, List<Difficulty> items) {
    }

    public record Vital(String name, String deviceClass, Count samples, Integer p50, Integer p95) {
    }

    public record Route(String method, String route, long requests, int p50Ms, int p95Ms, int maxMs) {
    }

    public record Screen(String screen, Count samples, Integer lcpP95) {
    }

    public record Speed(String from, String to, List<Vital> vitals, List<Route> routes, List<Screen> slowestScreens) {
    }

    public record Share(String name, Count accounts) {
    }

    public record Hour(int weekday, int hour, Count events) {
    }

    public record Devices(String from, String to, List<Share> os, List<Share> browsers, List<Share> installed,
                          Count pushSubscribed, Count activeAccounts, List<Hour> hourly) {
    }

    public record VisitScreen(String screen, Count views, Count accounts, Integer medianMs, Count endedVisits) {
    }

    public record NextScreen(String from, String to, Count count) {
    }

    public record Click(String name, Count count, Count accounts) {
    }

    public record Visits(String from, String to, Count visits, Count people, Count views, Double viewsPerVisit,
                         List<Day> days, List<VisitScreen> screens, List<NextScreen> nextScreens, List<Click> clicks) {
    }

    public record Alert(String id, String rule, String key, String message, String firstAt, String lastAt,
                        boolean active) {
    }
}
