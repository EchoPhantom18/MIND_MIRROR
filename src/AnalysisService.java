import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AnalysisService {
    private static final List<String> EMOTION_ORDER =
            List.of("joy", "sadness", "anger", "fear", "disgust", "surprise", "neutral");
    private static final Map<String, List<String>> TOPIC_KEYWORDS = createTopicKeywords();
    private static final Map<String, List<String>> SUPPORT_KEYWORDS = createSupportKeywords();
    private static final Map<String, String> TOPIC_LABELS = createTopicLabels();
    private static final Map<String, String> SUPPORT_LABELS = createSupportLabels();

    private final ModelGateway modelGateway;

    AnalysisService(ModelGateway modelGateway) {
        this.modelGateway = modelGateway;
    }

    boolean hasLiveModels() {
        return modelGateway.hasLiveModels();
    }

    MoodSuggestion suggestMood(String content, double sleepHours, int activityMinutes, List<JournalEntry> history) {
        SentimentResult sentiment = modelGateway.analyzeSentiment(content);
        EmotionResult emotion = modelGateway.analyzeEmotion(content);
        Map<String, Double> emotions = normalizeEmotionMap(emotion.scores());
        String dominantEmotion = emotion.dominant();
        String primaryTopic = detectPrimaryCategory(content, TOPIC_KEYWORDS);
        String supportPhrase = detectSupportPhrase(content);
        String mood = inferSuggestedMood(content, sentiment, dominantEmotion, emotions, sleepHours, activityMinutes);
        double confidence = computeMoodSuggestionConfidence(content, sentiment, dominantEmotion, emotions, mood, sleepHours, activityMinutes);
        String rationale = buildMoodSuggestionRationale(mood, sentiment.label(), dominantEmotion, primaryTopic, supportPhrase, history, sleepHours, activityMinutes);
        String mode = sentiment.mode().equals("Hugging Face live models") && emotion.mode().equals("Hugging Face live models")
                ? "Hugging Face live models"
                : "Local heuristic fallback";
        return new MoodSuggestion(
                mood,
                sentiment.label(),
                dominantEmotion,
                AppUtil.round(confidence),
                rationale,
                mode);
    }

    AnalysisResult analyze(String content, String mood, double sleepHours, int activityMinutes, List<JournalEntry> history) {
        SentimentResult sentiment = modelGateway.analyzeSentiment(content);
        EmotionResult emotion = modelGateway.analyzeEmotion(content);
        Map<String, Double> emotions = normalizeEmotionMap(emotion.scores());

        double moodBase = switch (AppUtil.normalizeMood(mood)) {
            case "overwhelmed" -> 24.0;
            case "low" -> 38.0;
            case "steady" -> 56.0;
            case "good" -> 74.0;
            case "energized" -> 88.0;
            default -> 56.0;
        };
        double sentimentBase = switch (sentiment.label()) {
            case "positive" -> 78.0 + (sentiment.score() * 10.0);
            case "negative" -> 28.0 - (sentiment.score() * 6.0);
            default -> 55.0;
        };
        double emotionBase = AppUtil.clamp(
                50
                        + emotions.getOrDefault("joy", 0.0) * 38
                        + emotions.getOrDefault("surprise", 0.0) * 12
                        - emotions.getOrDefault("sadness", 0.0) * 32
                        - emotions.getOrDefault("anger", 0.0) * 24
                        - emotions.getOrDefault("fear", 0.0) * 20
                        - emotions.getOrDefault("disgust", 0.0) * 18,
                0,
                100);
        double physiologyBase = AppUtil.clamp((sleepHours / 8.0) * 60 + (Math.min(activityMinutes, 120) / 120.0) * 40, 0, 100);
        double moodScore = AppUtil.clamp(
                moodBase * 0.40
                        + sentimentBase * 0.25
                        + emotionBase * 0.25
                        + physiologyBase * 0.10,
                0,
                100);
        if (sleepHours > 0 && sleepHours < 5.5) {
            moodScore = AppUtil.clamp(moodScore - 6, 0, 100);
        }
        String dominantEmotion = emotion.dominant();
        InsightContext context = buildInsightContext(history, content, dominantEmotion, sentiment.label(), moodScore, sleepHours, activityMinutes);
        String insight = buildInsight(sentiment.label(), dominantEmotion, sleepHours, activityMinutes, moodScore, context);
        String prompt = buildPrompt(dominantEmotion, AppUtil.normalizeMood(mood), moodScore, context);
        String nudge = buildNudge(sleepHours, activityMinutes, moodScore, dominantEmotion, context);
        String mode = sentiment.mode().equals("Hugging Face live models") && emotion.mode().equals("Hugging Face live models")
                ? "Hugging Face live models"
                : "Local heuristic fallback";

        return new AnalysisResult(
                sentiment.label(),
                sentiment.score(),
                emotions,
                dominantEmotion,
                AppUtil.round(moodScore),
                insight,
                prompt,
                nudge,
                mode);
    }

    Map<String, Object> buildDashboard(List<JournalEntry> entries) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (entries.isEmpty()) {
            payload.put("hasEntries", false);
            payload.put("weeklySummary", "Start with a journal entry to build your emotional baseline.");
            payload.put("reflectivePrompt", "What has been taking up the most emotional space for you lately?");
            payload.put("nudge", "A few sentences is enough. Consistency matters more than length.");
            payload.put("metrics", AppUtil.mapOf(
                    "totalEntries", 0,
                    "averageMood", 0,
                    "dominantEmotion", "Neutral",
                    "lowMoodStreak", 0,
                    "averageSleep", 0,
                    "averageActivity", 0));
            payload.put("waveform", List.of());
            payload.put("emotionProfile", List.of());
            payload.put("patterns", List.of("No data yet. Your first few entries will shape the baseline."));
            payload.put("recentEntries", List.of());
            payload.put("sentimentMix", AppUtil.mapOf("positive", 0, "neutral", 0, "negative", 0));
            payload.put("modelMode", modelGateway.hasLiveModels() ? "Hugging Face live models" : "Local heuristic fallback");
            return payload;
        }

        List<JournalEntry> ascending = entries.stream()
                .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                .toList();
        List<JournalEntry> descending = new ArrayList<>(ascending);
        java.util.Collections.reverse(descending);

        double averageMood = ascending.stream().mapToDouble(JournalEntry::moodScore).average().orElse(0);
        double averageSleep = ascending.stream().mapToDouble(JournalEntry::sleepHours).average().orElse(0);
        double averageActivity = ascending.stream().mapToInt(JournalEntry::activityMinutes).average().orElse(0);
        int lowMoodStreak = computeLowMoodStreak(descending);
        String dominantEmotion = computeDominantEmotion(ascending);
        List<Map<String, Object>> waveform = ascending.stream()
                .skip(Math.max(0, ascending.size() - 14L))
                .map(entry -> AppUtil.mapOf(
                        "date", AppUtil.DATE_FORMAT.format(Instant.ofEpochMilli(entry.createdAt())),
                        "score", AppUtil.round(entry.moodScore()),
                        "emotion", AppUtil.titleCase(entry.dominantEmotion()),
                        "sentiment", AppUtil.titleCase(entry.sentimentLabel())))
                .toList();
        List<Map<String, Object>> emotionProfile = buildEmotionProfile(ascending);
        Map<String, Integer> sentimentMix = buildSentimentMix(ascending);
        List<String> patterns = buildPatterns(ascending);
        String weeklySummary = buildWeeklySummary(ascending, averageMood, dominantEmotion, patterns);
        JournalEntry latest = descending.get(0);

        payload.put("hasEntries", true);
        payload.put("weeklySummary", weeklySummary);
        payload.put("reflectivePrompt", latest.prompt());
        payload.put("nudge", latest.nudge());
        payload.put("modelMode", latest.modelMode());
        payload.put("metrics", AppUtil.mapOf(
                "totalEntries", ascending.size(),
                "averageMood", AppUtil.round(averageMood),
                "dominantEmotion", AppUtil.titleCase(dominantEmotion),
                "lowMoodStreak", lowMoodStreak,
                "averageSleep", AppUtil.round(averageSleep),
                "averageActivity", AppUtil.round(averageActivity)));
        payload.put("waveform", waveform);
        payload.put("emotionProfile", emotionProfile);
        payload.put("patterns", patterns);
        payload.put("recentEntries", descending.stream().limit(6).map(JournalEntry::toClientMap).toList());
        payload.put("sentimentMix", sentimentMix);
        return payload;
    }

    private Map<String, Double> normalizeEmotionMap(Map<String, Double> raw) {
        Map<String, Double> normalized = new LinkedHashMap<>();
        double total = 0.0;
        for (String emotion : EMOTION_ORDER) {
            double value = Math.max(0.0, raw.getOrDefault(emotion, 0.0));
            normalized.put(emotion, value);
            total += value;
        }
        if (total <= 0.0001) {
            normalized.put("neutral", 1.0);
            total = 1.0;
        }
        for (String emotion : EMOTION_ORDER) {
            normalized.put(emotion, AppUtil.round(normalized.getOrDefault(emotion, 0.0) / total));
        }
        return normalized;
    }

    private int computeLowMoodStreak(List<JournalEntry> descending) {
        int streak = 0;
        for (JournalEntry entry : descending) {
            if (entry.moodScore() < 45 || "negative".equals(entry.sentimentLabel())) {
                streak++;
            } else {
                break;
            }
        }
        return streak;
    }

    private String computeDominantEmotion(List<JournalEntry> entries) {
        Map<String, Double> totals = new HashMap<>();
        for (JournalEntry entry : entries) {
            for (Map.Entry<String, Double> emotion : entry.emotions().entrySet()) {
                totals.merge(emotion.getKey(), emotion.getValue(), Double::sum);
            }
        }
        return totals.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("neutral");
    }

    private List<Map<String, Object>> buildEmotionProfile(List<JournalEntry> entries) {
        Map<String, Double> totals = new LinkedHashMap<>();
        for (String emotion : EMOTION_ORDER) {
            totals.put(emotion, 0.0);
        }
        for (JournalEntry entry : entries) {
            for (String emotion : EMOTION_ORDER) {
                totals.merge(emotion, entry.emotions().getOrDefault(emotion, 0.0), Double::sum);
            }
        }
        double entryCount = Math.max(1, entries.size());
        return totals.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .filter(entry -> entry.getValue() > 0.0)
                .map(entry -> AppUtil.mapOf(
                        "label", AppUtil.titleCase(entry.getKey()),
                        "value", AppUtil.round((entry.getValue() / entryCount) * 100)))
                .toList();
    }

    private Map<String, Integer> buildSentimentMix(List<JournalEntry> entries) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("positive", 0);
        counts.put("neutral", 0);
        counts.put("negative", 0);
        for (JournalEntry entry : entries) {
            counts.computeIfPresent(entry.sentimentLabel(), (key, value) -> value + 1);
        }
        return counts;
    }

    private List<String> buildPatterns(List<JournalEntry> entries) {
        List<String> patterns = new ArrayList<>();
        List<JournalEntry> lowMood = entries.stream().filter(entry -> entry.moodScore() < 45).toList();
        List<JournalEntry> highMood = entries.stream().filter(entry -> entry.moodScore() >= 65).toList();
        if (!lowMood.isEmpty()) {
            double lowSleep = lowMood.stream().mapToDouble(JournalEntry::sleepHours).average().orElse(0);
            if (lowSleep > 0 && lowSleep < 6.2) {
                patterns.add("Lower-scoring entries are clustering with shorter sleep windows.");
            }
            double lowActivity = lowMood.stream().mapToInt(JournalEntry::activityMinutes).average().orElse(0);
            if (lowActivity < 20) {
                patterns.add("Low-energy days also look lighter on activity, which may be reinforcing the dip.");
            }
            Map.Entry<String, Integer> lowMoodTopic = topCountEntry(countTopics(lowMood), 2);
            if (lowMoodTopic != null) {
                patterns.add("Lower-scoring entries often mention " + topicLabel(lowMoodTopic.getKey()) + ".");
            }
        }
        if (!highMood.isEmpty()) {
            double highActivity = highMood.stream().mapToInt(JournalEntry::activityMinutes).average().orElse(0);
            if (highActivity >= 30) {
                patterns.add("Your strongest days tend to come with more physical movement.");
            }
            Map.Entry<String, Integer> highMoodSupport = topCountEntry(countSupports(highMood), 2);
            if (highMoodSupport != null) {
                patterns.add("Your steadier entries repeatedly include " + supportLabel(highMoodSupport.getKey()) + ".");
            }
        }
        String dominantEmotion = computeDominantEmotion(entries);
        patterns.add("The most persistent emotional signal lately is " + AppUtil.titleCase(dominantEmotion) + ".");
        return patterns.stream().distinct().limit(3).toList();
    }

    private String buildWeeklySummary(List<JournalEntry> entries, double averageMood, String dominantEmotion, List<String> patterns) {
        long now = Instant.now().toEpochMilli();
        long sevenDaysAgo = now - Duration.ofDays(7).toMillis();
        long fourteenDaysAgo = now - Duration.ofDays(14).toMillis();
        List<JournalEntry> lastWeek = entries.stream().filter(entry -> entry.createdAt() >= sevenDaysAgo).toList();
        List<JournalEntry> previousWindow = entries.stream()
                .filter(entry -> entry.createdAt() < sevenDaysAgo && entry.createdAt() >= fourteenDaysAgo)
                .toList();
        double currentAverage = lastWeek.stream().mapToDouble(JournalEntry::moodScore).average().orElse(averageMood);
        double previousAverage = previousWindow.stream().mapToDouble(JournalEntry::moodScore).average().orElse(currentAverage);
        String direction;
        if (currentAverage >= previousAverage + 5) {
            direction = "lighter";
        } else if (currentAverage <= previousAverage - 5) {
            direction = "heavier";
        } else {
            direction = "steady";
        }
        StringBuilder summary = new StringBuilder();
        summary.append("Your emotional baseline looks ").append(direction).append(" this week");
        summary.append(" with ").append(AppUtil.titleCase(dominantEmotion)).append(" appearing most often.");
        if (!patterns.isEmpty()) {
            summary.append(' ').append(patterns.get(0));
        }
        return summary.toString();
    }

    private String buildInsight(String sentiment, String dominantEmotion, double sleepHours, int activityMinutes, double moodScore, InsightContext context) {
        String focusTopic = firstNonBlank(context.primaryTopicLabel(), context.recurringTopicLabel());
        StringBuilder insight = new StringBuilder();
        insight.append("Sentiment leans ").append(AppUtil.titleCase(sentiment));
        insight.append(" with ").append(AppUtil.titleCase(dominantEmotion)).append(" carrying the strongest signal");
        if (focusTopic != null) {
            insight.append(" around ").append(focusTopic);
        }
        insight.append('.');
        if (context.recurringTopicCount() >= 2 && context.recurringTopicLabel() != null) {
            insight.append(' ').append("The same theme has shown up repeatedly in recent entries: ").append(context.recurringTopicLabel()).append('.');
        } else if (sleepHours > 0 && sleepHours < 6) {
            insight.append(" Short sleep may be amplifying today's tone.");
        } else if (activityMinutes < 20) {
            insight.append(" A lighter activity day may be reducing emotional lift.");
        }
        if (moodScore >= 70 && context.currentSupportPhrase() != null) {
            insight.append(' ').append("This entry softened after ").append(context.currentSupportPhrase()).append('.');
        } else if (moodScore < 45) {
            insight.append(" Treat the next 24 hours as a recovery window.");
        }
        return insight.toString();
    }

    private String buildPrompt(String dominantEmotion, String mood, double moodScore, InsightContext context) {
        String topic = firstNonBlank(context.primaryTopicLabel(), context.recurringTopicLabel());
        String supportPhrase = context.currentSupportPhrase();

        return switch (dominantEmotion) {
            case "sadness" -> supportPhrase != null
                    ? "Even with the heaviness, " + supportPhrase + " seems to have helped a little. What softened things, even briefly, and how can you reach for that sooner next time?"
                    : topic != null
                            ? "What feels heaviest around " + topic + " right now, and what would make tomorrow even 5% gentler?"
                            : "What felt heaviest today, and what would make tomorrow even 5% gentler?";
            case "anger" -> topic != null
                    ? "This entry carries frustration around " + topic + ". Which boundary felt pressured there, and how could you protect it tomorrow?"
                    : "Which boundary felt pressured today, and how could you protect it tomorrow?";
            case "fear" -> topic != null
                    ? "A lot of this entry seems tied to uncertainty around " + topic + ". What part of it is actually in your control over the next 24 hours?"
                    : "What uncertainty kept looping in your head, and what grounded fact can you return to?";
            case "joy" -> supportPhrase != null
                    ? "You sounded lighter after " + supportPhrase + ". What about that helped most, and how can you make space for it again this week?"
                    : topic != null
                            ? "What about " + topic + " felt different in a good way today, and how can you repeat more of that this week?"
                            : "What gave you energy today, and how can you repeat it this week?";
            case "surprise" -> topic != null
                    ? "Something around " + topic + " caught you off guard. What did that moment reveal about what you need?"
                    : "What caught you off guard today, and what did it reveal about your needs?";
            case "disgust" -> topic != null
                    ? "Something about " + topic + " felt draining or misaligned. What part of it do you need more distance from?"
                    : "What felt draining or misaligned today, and what distance would help?";
            default -> context.recurringTopicCount() >= 2 && context.recurringTopicLabel() != null
                    ? context.recurringTopicLabel() + " has shown up in several recent entries. What keeps repeating there, and what do you want to understand better about it?"
                    : supportPhrase != null && moodScore >= 60
                            ? "You seemed steadier after " + supportPhrase + ". What about that felt supportive, and how can you protect more of it?"
                            : topic != null
                                    ? "What stands out most about " + topic + " in this entry, and what still feels unresolved there?"
                                    : moodScore < 45 || "overwhelmed".equals(mood)
                                            ? "If you kept this entry gentle and honest, what is the smallest next step you need?"
                                            : "What helped you stay steady today, and how can you protect more of it?";
        };
    }

    private String buildNudge(double sleepHours, int activityMinutes, double moodScore, String dominantEmotion, InsightContext context) {
        String topic = firstNonBlank(context.primaryTopicLabel(), context.lowMoodTopicLabel(), context.recurringTopicLabel());

        if (context.lowMoodWindow() >= 2 && context.lowSleepCorrelation() >= 2) {
            return "In " + context.lowSleepCorrelation() + " of your last " + context.lowMoodWindow() + " lower-scoring entries, sleep was under about 6 hours. Protect an earlier wind-down tonight and see if tomorrow starts steadier.";
        }
        if (context.lowMoodWindow() >= 2 && context.lowActivityCorrelation() >= 2) {
            return "In " + context.lowActivityCorrelation() + " of your last " + context.lowMoodWindow() + " lower-scoring entries, activity stayed under 20 minutes. A short walk or stretch is likely to be the quickest lever tomorrow.";
        }
        if (context.lowMoodTopicCount() >= 2 && context.lowMoodTopicLabel() != null) {
            return "Your lower-scoring entries keep circling back to " + context.lowMoodTopicLabel() + ". Add one small buffer before or after that trigger tomorrow so it does not spill into the rest of the day.";
        }
        if (context.steadySupportCount() >= 2 && context.steadySupportLabel() != null && moodScore >= 60) {
            return "Across your steadier entries, " + context.steadySupportLabel() + " shows up often. Protecting that earlier in the day may help keep the baseline stable.";
        }
        if (moodScore < 40) {
            return topic != null
                    ? "This looks like a recovery day. Keep expectations smaller around " + topic + " and protect one concrete support point tonight."
                    : "Keep tomorrow lighter: shrink the to-do list, anchor one support point, and protect your evening.";
        }
        if (sleepHours > 0 && sleepHours < 6) {
            return "Your journal and recent patterns both point to sleep as a lever. An earlier wind-down tonight could shift tomorrow's baseline.";
        }
        if (activityMinutes < 20) {
            return context.steadySupportLabel() != null && context.steadySupportLabel().contains("movement")
                    ? "Movement shows up on your steadier days. Even 10 to 15 minutes tomorrow may lift your starting point."
                    : "A short walk, stretch, or five-minute reset may help move tomorrow's emotional starting point.";
        }
        if ("joy".equals(dominantEmotion) && moodScore > 70 && context.currentSupportPhrase() != null) {
            return "This entry suggests " + context.currentSupportPhrase() + " helped you feel lighter. Try protecting that before the day gets crowded.";
        }
        if (context.emotionTrendCount() >= 2) {
            return switch (context.emotionTrend()) {
                case "fear" -> "Fear has been the most repeated recent signal. Keep tomorrow smaller: decide the one uncertainty you can act on and let the rest wait.";
                case "sadness" -> "Sadness has been showing up repeatedly. Keep tomorrow gentler and reduce avoidable friction where you can.";
                case "anger" -> "Frustration has been recurring lately. One clearer boundary tomorrow may do more than pushing harder.";
                case "joy" -> "Joy has been recurring recently. Name what is working while it is still fresh so you can repeat it intentionally.";
                default -> "Stay curious rather than judgmental. The goal is pattern awareness, not a perfect day.";
            };
        }
        return "Stay curious rather than judgmental. The goal is pattern awareness, not a perfect day.";
    }

    private InsightContext buildInsightContext(List<JournalEntry> history, String content, String dominantEmotion, String sentiment, double moodScore, double sleepHours, int activityMinutes) {
        int startIndex = Math.max(0, history.size() - 5);
        List<JournalEntry> recentHistory = history.subList(startIndex, history.size());
        List<EntrySignal> signals = new ArrayList<>();
        for (JournalEntry entry : recentHistory) {
            signals.add(createSignal(entry.content(), entry.moodScore(), entry.sleepHours(), entry.activityMinutes(), entry.dominantEmotion(), entry.sentimentLabel()));
        }

        EntrySignal currentSignal = createSignal(content, moodScore, sleepHours, activityMinutes, dominantEmotion, sentiment);
        signals.add(currentSignal);

        Map.Entry<String, Integer> recurringTopic = topCountEntry(countTopics(signals), 2);
        List<EntrySignal> lowMoodSignals = signals.stream()
                .filter(signal -> signal.moodScore() < 45 || "negative".equals(signal.sentiment()))
                .toList();
        Map.Entry<String, Integer> lowMoodTopic = topCountEntry(countTopics(lowMoodSignals), 2);
        List<EntrySignal> steadySignals = signals.stream()
                .filter(signal -> signal.moodScore() >= 60 || "positive".equals(signal.sentiment()))
                .toList();
        Map.Entry<String, Integer> steadySupport = topCountEntry(countSupports(steadySignals), 2);

        int lowSleepCorrelation = (int) lowMoodSignals.stream()
                .filter(signal -> signal.sleepHours() > 0 && signal.sleepHours() < 6.2)
                .count();
        int lowActivityCorrelation = (int) lowMoodSignals.stream()
                .filter(signal -> signal.activityMinutes() < 20)
                .count();

        int emotionWindowStart = Math.max(0, signals.size() - 3);
        Map.Entry<String, Integer> emotionTrend = topCountEntry(countEmotions(signals.subList(emotionWindowStart, signals.size())), 2);

        return new InsightContext(
                currentSignal.primaryTopic(),
                topicLabel(currentSignal.primaryTopic()),
                recurringTopic == null ? null : recurringTopic.getKey(),
                recurringTopic == null ? null : topicLabel(recurringTopic.getKey()),
                recurringTopic == null ? 0 : recurringTopic.getValue(),
                currentSignal.primarySupport(),
                currentSignal.supportPhrase(),
                steadySupport == null ? null : steadySupport.getKey(),
                steadySupport == null ? null : supportLabel(steadySupport.getKey()),
                steadySupport == null ? 0 : steadySupport.getValue(),
                lowSleepCorrelation,
                lowActivityCorrelation,
                lowMoodSignals.size(),
                lowMoodTopic == null ? null : lowMoodTopic.getKey(),
                lowMoodTopic == null ? null : topicLabel(lowMoodTopic.getKey()),
                lowMoodTopic == null ? 0 : lowMoodTopic.getValue(),
                emotionTrend == null ? null : emotionTrend.getKey(),
                emotionTrend == null ? 0 : emotionTrend.getValue());
    }

    private EntrySignal createSignal(String content, double moodScore, double sleepHours, int activityMinutes, String dominantEmotion, String sentiment) {
        String primaryTopic = detectPrimaryCategory(content, TOPIC_KEYWORDS);
        String primarySupport = detectPrimaryCategory(content, SUPPORT_KEYWORDS);
        return new EntrySignal(
                moodScore,
                sleepHours,
                activityMinutes,
                dominantEmotion,
                sentiment,
                primaryTopic,
                primarySupport,
                detectSupportPhrase(content));
    }

    private Map<String, Integer> countTopics(List<?> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Object item : items) {
            String topic = null;
            if (item instanceof EntrySignal signal) {
                topic = signal.primaryTopic();
            } else if (item instanceof JournalEntry entry) {
                topic = detectPrimaryCategory(entry.content(), TOPIC_KEYWORDS);
            }
            if (topic != null) {
                counts.merge(topic, 1, Integer::sum);
            }
        }
        return counts;
    }

    private Map<String, Integer> countSupports(List<?> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Object item : items) {
            String support = null;
            if (item instanceof EntrySignal signal) {
                support = signal.primarySupport();
            } else if (item instanceof JournalEntry entry) {
                support = detectPrimaryCategory(entry.content(), SUPPORT_KEYWORDS);
            }
            if (support != null) {
                counts.merge(support, 1, Integer::sum);
            }
        }
        return counts;
    }

    private Map<String, Integer> countEmotions(List<EntrySignal> signals) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (EntrySignal signal : signals) {
            if (signal.dominantEmotion() != null && !signal.dominantEmotion().isBlank()) {
                counts.merge(signal.dominantEmotion(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private Map.Entry<String, Integer> topCountEntry(Map<String, Integer> counts, int minimumCount) {
        return counts.entrySet().stream()
                .filter(entry -> entry.getValue() >= minimumCount)
                .max(Map.Entry.comparingByValue())
                .orElse(null);
    }

    private String detectPrimaryCategory(String content, Map<String, List<String>> lexicon) {
        String lowered = content == null ? "" : content.toLowerCase();
        String bestCategory = null;
        int bestScore = 0;
        for (Map.Entry<String, List<String>> entry : lexicon.entrySet()) {
            int score = countMatches(lowered, entry.getValue());
            if (score > bestScore) {
                bestScore = score;
                bestCategory = entry.getKey();
            }
        }
        return bestScore == 0 ? null : bestCategory;
    }

    private int countMatches(String text, List<String> keywords) {
        int matches = 0;
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                matches++;
            }
        }
        return matches;
    }

    private String inferSuggestedMood(String content, SentimentResult sentiment, String dominantEmotion, Map<String, Double> emotions, double sleepHours, int activityMinutes) {
        String lowered = content == null ? "" : content.toLowerCase();
        double joy = emotions.getOrDefault("joy", 0.0);
        double sadness = emotions.getOrDefault("sadness", 0.0);
        double anger = emotions.getOrDefault("anger", 0.0);
        double fear = emotions.getOrDefault("fear", 0.0);
        double disgust = emotions.getOrDefault("disgust", 0.0);
        double surprise = emotions.getOrDefault("surprise", 0.0);

        boolean highIntensity = containsAny(lowered, List.of(
                "overwhelmed", "panic", "panicking", "anxious", "anxiety", "stressed", "stress",
                "too much", "spiraling", "spiralling", "burnt out", "burned out", "pressure", "pressured"));
        boolean lowEnergy = containsAny(lowered, List.of(
                "tired", "empty", "numb", "sad", "down", "lonely", "hopeless", "exhausted",
                "unmotivated", "cry", "cried", "heavy", "drained"));
        boolean uplift = containsAny(lowered, List.of(
                "grateful", "excited", "happy", "calm", "peaceful", "proud", "relieved", "good",
                "great", "better", "hopeful", "motivated", "energized", "productive", "lighter"));

        String mood;
        if ("positive".equals(sentiment.label()) && joy >= 0.52 && sentiment.score() >= 0.72
                && (surprise >= 0.14 || containsAny(lowered, List.of("excited", "energized", "motivated", "amazing", "best")))) {
            mood = "energized";
        } else if (("anger".equals(dominantEmotion) || "fear".equals(dominantEmotion) || anger + fear + disgust >= 0.55)
                && ("negative".equals(sentiment.label()) || highIntensity)) {
            mood = "overwhelmed";
        } else if (("sadness".equals(dominantEmotion) || sadness >= 0.34 || lowEnergy) && "negative".equals(sentiment.label())) {
            mood = highIntensity && anger + fear >= 0.24 ? "overwhelmed" : "low";
        } else if ("positive".equals(sentiment.label()) && (joy >= 0.28 || uplift)) {
            mood = joy >= 0.46 ? "energized" : "good";
        } else if ("negative".equals(sentiment.label())) {
            mood = anger + fear >= sadness ? "overwhelmed" : "low";
        } else if ("neutral".equals(sentiment.label()) && (sadness >= 0.30 || lowEnergy)) {
            mood = "low";
        } else if ("neutral".equals(sentiment.label()) && (joy >= 0.24 || uplift)) {
            mood = "good";
        } else {
            mood = "steady";
        }

        boolean shortSleep = sleepHours > 0 && sleepHours < 5.8;
        boolean strongSleep = sleepHours >= 7.4;
        boolean lowActivity = activityMinutes >= 0 && activityMinutes < 15;
        boolean strongActivity = activityMinutes >= 45;

        if (shortSleep && lowActivity) {
            if ("good".equals(mood)) {
                mood = "steady";
            } else if ("steady".equals(mood) && (lowEnergy || sadness >= 0.22 || "negative".equals(sentiment.label()))) {
                mood = "low";
            } else if ("low".equals(mood) && (highIntensity || anger + fear >= 0.24)) {
                mood = "overwhelmed";
            } else if ("energized".equals(mood)) {
                mood = "good";
            }
        } else {
            if (shortSleep) {
                if ("energized".equals(mood)) {
                    mood = "good";
                } else if ("steady".equals(mood) && (sadness >= 0.24 || fear >= 0.22 || "negative".equals(sentiment.label()))) {
                    mood = "low";
                }
            }
            if (lowActivity) {
                if ("good".equals(mood) && !"positive".equals(sentiment.label())) {
                    mood = "steady";
                } else if ("steady".equals(mood) && lowEnergy && sadness >= 0.18) {
                    mood = "low";
                }
            }
        }

        if (strongSleep && strongActivity) {
            if ("steady".equals(mood) && (joy >= 0.16 || "positive".equals(sentiment.label()) || uplift)) {
                mood = "good";
            } else if ("good".equals(mood) && joy >= 0.4 && (surprise >= 0.1 || uplift)) {
                mood = "energized";
            }
        } else if (strongSleep && "low".equals(mood) && !"negative".equals(sentiment.label()) && sadness < 0.4) {
            mood = "steady";
        }

        return mood;
    }

    private double computeMoodSuggestionConfidence(String content, SentimentResult sentiment, String dominantEmotion, Map<String, Double> emotions, String mood, double sleepHours, int activityMinutes) {
        double strongestEmotion = emotions.values().stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        double confidence = 52.0;
        confidence += Math.min(20.0, sentiment.score() * 18.0);
        confidence += strongestEmotion * 18.0;
        confidence += Math.min(8.0, Math.max(0, String.valueOf(content).trim().length() - 80) / 12.0);
        if (!"steady".equals(mood)) {
            confidence += 6.0;
        }
        if ("fear".equals(dominantEmotion) || "anger".equals(dominantEmotion) || "sadness".equals(dominantEmotion) || "joy".equals(dominantEmotion)) {
            confidence += 4.0;
        }

        boolean shortSleep = sleepHours > 0 && sleepHours < 5.8;
        boolean strongSleep = sleepHours >= 7.4;
        boolean lowActivity = activityMinutes >= 0 && activityMinutes < 15;
        boolean strongActivity = activityMinutes >= 45;

        if (("overwhelmed".equals(mood) || "low".equals(mood)) && (shortSleep || lowActivity)) {
            confidence += 5.0;
        }
        if (("good".equals(mood) || "energized".equals(mood)) && (strongSleep || strongActivity)) {
            confidence += 5.0;
        }
        if (("good".equals(mood) || "energized".equals(mood)) && shortSleep && lowActivity) {
            confidence -= 6.0;
        }
        if (("overwhelmed".equals(mood) || "low".equals(mood)) && strongSleep && strongActivity && "positive".equals(sentiment.label())) {
            confidence -= 5.0;
        }
        return AppUtil.clamp(confidence, 48.0, 97.0);
    }

    private String buildMoodSuggestionRationale(String mood, String sentiment, String dominantEmotion, String primaryTopic, String supportPhrase, List<JournalEntry> history, double sleepHours, int activityMinutes) {
        String recurringTopicLabel = null;
        if (history != null && !history.isEmpty()) {
            List<JournalEntry> recentHistory = history.stream()
                    .skip(Math.max(0, history.size() - 4L))
                    .toList();
            Map.Entry<String, Integer> recurringTopic = topCountEntry(countTopics(recentHistory), 2);
            recurringTopicLabel = recurringTopic == null ? null : topicLabel(recurringTopic.getKey());
        }

        boolean shortSleep = sleepHours > 0 && sleepHours < 5.8;
        boolean strongSleep = sleepHours >= 7.4;
        boolean lowActivity = activityMinutes >= 0 && activityMinutes < 15;
        boolean strongActivity = activityMinutes >= 45;
        String resolvedTopicLabel = firstNonBlank(topicLabel(primaryTopic), recurringTopicLabel);
        String rationale = switch (mood) {
            case "overwhelmed" -> resolvedTopicLabel != null
                    ? "The writing carries intense pressure around " + resolvedTopicLabel + "."
                    : "The writing carries strong pressure, fear, or frustration.";
            case "low" -> resolvedTopicLabel != null
                    ? "The journal feels heavier and lower-energy, especially around " + resolvedTopicLabel + "."
                    : "The journal feels heavier and lower-energy than a steady day.";
            case "good" -> supportPhrase != null
                    ? "The entry sounds lighter, with signs that " + supportPhrase + " helped."
                    : "The entry sounds lighter and more hopeful overall.";
            case "energized" -> supportPhrase != null
                    ? "The journal reads strongly positive and activated, especially after " + supportPhrase + "."
                    : "The journal reads clearly positive with strong upward energy.";
            default -> supportPhrase != null
                    ? "The entry feels relatively balanced, with " + supportPhrase + " helping you stay steady."
                    : "The entry feels relatively balanced without one intense signal taking over.";
        };

        if (("overwhelmed".equals(mood) || "low".equals(mood)) && shortSleep && lowActivity) {
            return rationale + " Short sleep and low movement may be intensifying the heaviness.";
        }
        if (("overwhelmed".equals(mood) || "low".equals(mood)) && shortSleep) {
            return rationale + " Short sleep looks like an extra drag on the emotional baseline.";
        }
        if (("overwhelmed".equals(mood) || "low".equals(mood)) && lowActivity) {
            return rationale + " Very low activity may be reinforcing the dip.";
        }
        if (("good".equals(mood) || "energized".equals(mood)) && strongSleep && strongActivity) {
            return rationale + " Sleep and movement both support a stronger reading today.";
        }
        if (("good".equals(mood) || "energized".equals(mood)) && strongSleep) {
            return rationale + " Your sleep context supports a steadier baseline today.";
        }
        if (("good".equals(mood) || "energized".equals(mood)) && strongActivity) {
            return rationale + " Your activity level supports a more lifted reading today.";
        }
        return rationale;
    }

    private String detectSupportPhrase(String content) {
        String lowered = content == null ? "" : content.toLowerCase();
        if (containsAny(lowered, List.of("walk", "walked", "walking"))) {
            return "your walk";
        }
        if (containsAny(lowered, List.of("run", "running", "gym", "exercise", "stretch", "outside"))) {
            return "movement";
        }
        if (containsAny(lowered, List.of("talked", "talking", "call", "called", "conversation", "texted"))
                && containsAny(lowered, List.of("friend", "friends", "family", "partner", "mom", "dad", "sister", "brother"))) {
            return "talking to someone supportive";
        }
        if (containsAny(lowered, List.of("friend", "friends", "family", "partner", "mom", "dad", "sister", "brother", "support"))) {
            return "feeling connected to someone";
        }
        if (containsAny(lowered, List.of("sleep", "slept", "rest", "nap", "bed", "wind-down"))) {
            return "getting more rest";
        }
        if (containsAny(lowered, List.of("routine", "schedule", "plan", "planned", "organized", "checklist"))) {
            return "having more structure";
        }
        if (containsAny(lowered, List.of("finished", "completed", "progress", "productive", "done", "achieved"))) {
            return "that sense of progress";
        }
        if (containsAny(lowered, List.of("meditation", "breathe", "breathing", "journal", "journaling", "prayer", "prayed"))) {
            return "a calming ritual";
        }
        return null;
    }

    private boolean containsAny(String text, List<String> keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private String topicLabel(String topic) {
        return topic == null ? null : TOPIC_LABELS.get(topic);
    }

    private String supportLabel(String support) {
        return support == null ? null : SUPPORT_LABELS.get(support);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static Map<String, List<String>> createTopicKeywords() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("work", List.of("work", "office", "boss", "manager", "meeting", "deadline", "project", "client", "team", "email", "job", "shift"));
        map.put("study", List.of("study", "studying", "exam", "class", "college", "school", "assignment", "lecture", "test", "semester", "marks"));
        map.put("relationships", List.of("friend", "friends", "partner", "boyfriend", "girlfriend", "relationship", "argued", "argument", "talk", "talking", "conversation", "texted"));
        map.put("family", List.of("family", "mom", "mother", "dad", "father", "parents", "sister", "brother", "home"));
        map.put("health", List.of("sleep", "tired", "exhausted", "sick", "health", "body", "energy", "panic", "anxious", "stress", "headache"));
        map.put("self-worth", List.of("ashamed", "guilty", "proud", "enough", "failure", "failing", "insecure", "confidence", "compare", "comparison"));
        map.put("future", List.of("future", "uncertain", "uncertainty", "worried", "worry", "tomorrow", "career", "plan", "planning", "scared", "what if"));
        map.put("routine", List.of("routine", "schedule", "habit", "morning", "night", "bed", "rest", "overloaded"));
        return map;
    }

    private static Map<String, List<String>> createSupportKeywords() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("movement", List.of("walk", "walked", "walking", "run", "running", "gym", "exercise", "stretch", "outside"));
        map.put("connection", List.of("friend", "friends", "call", "called", "talk", "talking", "conversation", "family", "partner", "support", "hug"));
        map.put("rest", List.of("sleep", "slept", "rest", "nap", "bed", "wind-down"));
        map.put("structure", List.of("plan", "planned", "routine", "schedule", "organized", "checklist", "focus"));
        map.put("achievement", List.of("completed", "finished", "progress", "productive", "done", "achieved"));
        map.put("calm", List.of("breathe", "breathing", "meditation", "journal", "journaling", "prayer", "prayed"));
        return map;
    }

    private static Map<String, String> createTopicLabels() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("work", "work pressure");
        map.put("study", "study load");
        map.put("relationships", "relationship tension");
        map.put("family", "family dynamics");
        map.put("health", "your energy and recovery");
        map.put("self-worth", "self-pressure");
        map.put("future", "uncertainty about what comes next");
        map.put("routine", "your daily routine");
        return map;
    }

    private static Map<String, String> createSupportLabels() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("movement", "movement");
        map.put("connection", "connection with someone supportive");
        map.put("rest", "rest");
        map.put("structure", "more structure");
        map.put("achievement", "small wins and progress");
        map.put("calm", "a calming ritual");
        return map;
    }

    private record EntrySignal(
            double moodScore,
            double sleepHours,
            int activityMinutes,
            String dominantEmotion,
            String sentiment,
            String primaryTopic,
            String primarySupport,
            String supportPhrase) {
    }

    private record InsightContext(
            String primaryTopic,
            String primaryTopicLabel,
            String recurringTopic,
            String recurringTopicLabel,
            int recurringTopicCount,
            String currentSupport,
            String currentSupportPhrase,
            String steadySupport,
            String steadySupportLabel,
            int steadySupportCount,
            int lowSleepCorrelation,
            int lowActivityCorrelation,
            int lowMoodWindow,
            String lowMoodTopic,
            String lowMoodTopicLabel,
            int lowMoodTopicCount,
            String emotionTrend,
            int emotionTrendCount) {
    }
}
