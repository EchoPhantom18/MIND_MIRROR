import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class WeeklyMoodService {
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final DateTimeFormatter DAY_SHORT = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_NUMBER = DateTimeFormatter.ofPattern("dd", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_FULL = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH);

    Map<String, Object> buildPayload(List<WeeklyMoodEntry> storedEntries, List<JournalEntry> journals) {
        Map<String, List<JournalEntry>> byDateKey = new LinkedHashMap<>();
        for (JournalEntry entry : journals.stream().sorted(Comparator.comparingLong(JournalEntry::createdAt)).toList()) {
            String dateKey = Instant.ofEpochMilli(entry.createdAt()).atZone(ZONE).toLocalDate().toString();
            byDateKey.computeIfAbsent(dateKey, ignored -> new ArrayList<>()).add(entry);
        }

        List<Map<String, Object>> days = new ArrayList<>();
        List<WeekMoodPoint> filledDays = new ArrayList<>();
        List<JournalEntry> currentWeekEntries = new ArrayList<>();
        LocalDate today = LocalDate.now(ZONE);
        LocalDate startOfWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        for (int index = 0; index < 7; index += 1) {
            LocalDate date = startOfWeek.plusDays(index);
            String dateKey = date.toString();
            List<JournalEntry> dayEntries = byDateKey.getOrDefault(dateKey, List.of());
            JournalEntry latest = dayEntries.isEmpty() ? null : dayEntries.get(dayEntries.size() - 1);
            boolean hasEntry = latest != null;
            String mood = hasEntry ? AppUtil.normalizeMood(latest.mood()) : "";
            double score = hasEntry ? latest.moodScore() : 0.0;
            String title = hasEntry ? blankToFallback(latest.title(), "Latest reflection") : "No reflection saved";
            String snippet = hasEntry ? trim(latest.content(), 120) : "Add a short journal entry and this day will fill in automatically.";

            days.add(AppUtil.mapOf(
                    "dayKey", dateKey,
                    "dayShort", date.format(DAY_SHORT),
                    "dayFull", date.format(DAY_FULL),
                    "dayNumber", date.format(DAY_NUMBER),
                    "mood", mood,
                    "score", AppUtil.round(score),
                    "isToday", date.equals(today),
                    "hasMood", hasEntry,
                    "hasEntry", hasEntry,
                    "entryCount", dayEntries.size(),
                    "title", title,
                    "snippet", snippet,
                    "dominantEmotion", hasEntry ? latest.dominantEmotion() : "",
                    "sentimentLabel", hasEntry ? latest.sentimentLabel() : "",
                    "createdLabel", hasEntry ? AppUtil.DATE_FORMAT.format(Instant.ofEpochMilli(latest.createdAt())) : ""));

            if (hasEntry) {
                currentWeekEntries.addAll(dayEntries);
                filledDays.add(new WeekMoodPoint(
                        dateKey,
                        date.format(DAY_SHORT),
                        mood,
                        score,
                        latest.dominantEmotion(),
                        latest.sentimentLabel(),
                        latest.sleepHours(),
                        latest.activityMinutes(),
                        dayEntries.size()));
            }
        }

        int completionCount = filledDays.size();
        MoodStats stats = calculateStats(filledDays);
        return AppUtil.mapOf(
                "days", days,
                "completionCount", completionCount,
                "complete", completionCount == 7,
                "summary", buildSummary(filledDays, currentWeekEntries, completionCount, stats),
                "chips", buildSummaryChips(filledDays, currentWeekEntries, completionCount, stats),
                "graph", buildGraph(days),
                "stats", AppUtil.mapOf(
                        "journalDays", completionCount,
                        "positiveDays", stats.positiveDays(),
                        "lowDays", stats.lowDays(),
                        "steadyDays", stats.steadyDays(),
                        "averageScore", AppUtil.round(stats.averageScore()),
                        "range", AppUtil.round(stats.range()),
                        "transitions", stats.transitions()));
    }

    private MoodStats calculateStats(List<WeekMoodPoint> filledDays) {
        if (filledDays.isEmpty()) {
            return new MoodStats(0, 0, 0, 0.0, 0.0, 0, false, false);
        }
        int positiveDays = 0;
        int lowDays = 0;
        int steadyDays = 0;
        int transitions = 0;
        double total = 0.0;
        double min = 100.0;
        double max = 0.0;
        String previousBand = null;
        for (WeekMoodPoint point : filledDays) {
            double score = point.score();
            total += score;
            min = Math.min(min, score);
            max = Math.max(max, score);
            String band = moodBand(point.mood(), point.score());
            switch (band) {
                case "positive" -> positiveDays++;
                case "low" -> lowDays++;
                default -> steadyDays++;
            }
            if (previousBand != null && !previousBand.equals(band)) {
                transitions++;
            }
            previousBand = band;
        }
        double averageScore = total / filledDays.size();
        double range = max - min;
        boolean instability = transitions >= 3 || range >= 32;
        boolean recovery = detectRecovery(filledDays);
        return new MoodStats(positiveDays, lowDays, steadyDays, averageScore, range, transitions, instability, recovery);
    }

    private boolean detectRecovery(List<WeekMoodPoint> filledDays) {
        if (filledDays.size() < 3) {
            return false;
        }
        int split = Math.max(1, filledDays.size() / 2);
        double firstAverage = filledDays.subList(0, split).stream().mapToDouble(WeekMoodPoint::score).average().orElse(0);
        double secondAverage = filledDays.subList(filledDays.size() - split, filledDays.size()).stream().mapToDouble(WeekMoodPoint::score).average().orElse(0);
        return secondAverage >= firstAverage + 8 || filledDays.get(filledDays.size() - 1).score() >= filledDays.get(0).score() + 10;
    }

    private String buildSummary(List<WeekMoodPoint> filledDays, List<JournalEntry> weeklyEntries, int completionCount, MoodStats stats) {
        if (completionCount == 0) {
            return "Daily journals fill this tracker automatically. Add today's reflection to start building your weekly story.";
        }

        String prefix = completionCount < 7 ? "So far this week, " : "This week, ";
        String body;
        if (stats.instability() && stats.recovery()) {
            body = "your entries show emotional fluctuation, but the later days suggest recovery is beginning.";
        } else if (stats.positiveDays() > stats.lowDays() + 1 && stats.instability()) {
            body = "you had more positive journal days than low ones, though the week still carried some swings.";
        } else if (stats.positiveDays() > stats.lowDays() + 1) {
            body = "your journals leaned more positive than low, with a steadier emotional base underneath.";
        } else if (stats.lowDays() > stats.positiveDays() + 1) {
            body = "your journals felt heavier overall, with more low days than lifted ones.";
        } else if (stats.steadyDays() >= Math.max(2, completionCount - 1) && !stats.instability()) {
            body = "your journal tone stayed fairly steady, without sharp swings from day to day.";
        } else {
            body = "your entries captured a mix of lighter and heavier moments without one mood taking over completely.";
        }

        long lowSleepEntries = weeklyEntries.stream().filter(entry -> entry.sleepHours() > 0 && entry.sleepHours() < 6).count();
        if (lowSleepEntries >= 2 && stats.lowDays() > 0) {
            body += " Short sleep is also showing up on the harder days.";
        }
        return prefix + body;
    }

    private List<String> buildSummaryChips(List<WeekMoodPoint> filledDays, List<JournalEntry> weeklyEntries, int completionCount, MoodStats stats) {
        List<String> chips = new ArrayList<>();
        chips.add(completionCount + "/7 journal days");
        if (completionCount > 0) {
            chips.add("Avg mood " + averageMoodLabel(stats.averageScore()));
        }
        String dominantEmotion = dominantEmotion(filledDays);
        if (dominantEmotion != null) {
            chips.add(AppUtil.titleCase(dominantEmotion) + " most common");
        }
        if (stats.recovery()) {
            chips.add("Recovery trend");
        } else if (stats.instability()) {
            chips.add("High fluctuation");
        }
        return chips.stream().distinct().limit(3).toList();
    }

    private String averageMoodLabel(double score) {
        if (score >= 82) {
            return "Elevated";
        }
        if (score >= 68) {
            return "Lifted";
        }
        if (score >= 52) {
            return "Calm";
        }
        if (score >= 38) {
            return "Rebuilding";
        }
        return "Strained";
    }

    private String dominantEmotion(List<WeekMoodPoint> filledDays) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (WeekMoodPoint point : filledDays) {
            if (point.dominantEmotion() != null && !point.dominantEmotion().isBlank()) {
                counts.merge(point.dominantEmotion(), 1, Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private List<Map<String, Object>> buildGraph(List<Map<String, Object>> days) {
        List<Map<String, Object>> graph = new ArrayList<>();
        for (Map<String, Object> day : days) {
            graph.add(AppUtil.mapOf(
                    "label", day.get("dayShort"),
                    "mood", day.get("mood"),
                    "score", day.get("hasEntry").equals(Boolean.TRUE) ? day.get("score") : null,
                    "hasMood", day.get("hasEntry"),
                    "hasEntry", day.get("hasEntry")));
        }
        return graph;
    }

    private String moodBand(String mood, double score) {
        String normalized = AppUtil.normalizeMood(mood);
        if ("good".equals(normalized) || "energized".equals(normalized) || score >= 68) {
            return "positive";
        }
        if ("low".equals(normalized) || "overwhelmed".equals(normalized) || score < 46) {
            return "low";
        }
        return "steady";
    }

    private String blankToFallback(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String trim(String value, int limit) {
        String text = value == null ? "" : value.trim();
        return text.length() > limit ? text.substring(0, limit - 3) + "..." : text;
    }

    private record WeekMoodPoint(
            String dateKey,
            String label,
            String mood,
            double score,
            String dominantEmotion,
            String sentimentLabel,
            double sleepHours,
            int activityMinutes,
            int entryCount) {
    }

    private record MoodStats(
            int positiveDays,
            int lowDays,
            int steadyDays,
            double averageScore,
            double range,
            int transitions,
            boolean instability,
            boolean recovery) {
    }
}