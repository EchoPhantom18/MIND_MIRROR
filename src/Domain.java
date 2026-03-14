import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class AppUtil {
    static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH).withZone(ZoneId.systemDefault());

    private AppUtil() {
    }

    static Map<String, Object> mapOf(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int index = 0; index < keyValues.length; index += 2) {
            map.put(String.valueOf(keyValues[index]), keyValues[index + 1]);
        }
        return map;
    }

    static double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static String normalizeMood(String mood) {
        String normalized = mood == null ? "" : mood.trim().toLowerCase(Locale.ENGLISH);
        return switch (normalized) {
            case "overwhelmed", "low", "steady", "good", "energized" -> normalized;
            default -> "steady";
        };
    }

    static double moodScoreForMood(String mood) {
        return switch (normalizeMood(mood)) {
            case "overwhelmed" -> 20.0;
            case "low" -> 38.0;
            case "steady" -> 58.0;
            case "good" -> 76.0;
            case "energized" -> 92.0;
            default -> 58.0;
        };
    }

    static String titleCase(String value) {
        if (value == null || value.isBlank()) {
            return "Neutral";
        }
        String lowered = value.toLowerCase(Locale.ENGLISH);
        return Character.toUpperCase(lowered.charAt(0)) + lowered.substring(1);
    }

    static String randomId() {
        return UUID.randomUUID().toString();
    }
}

final class ApiException extends RuntimeException {
    private final int statusCode;

    ApiException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    int statusCode() {
        return statusCode;
    }
}

record PasswordBundle(String hash, String salt) {
}

record User(String id, String name, String email, String passwordHash, String passwordSalt, long createdAt) {
    Map<String, Object> toStorageMap() {
        return AppUtil.mapOf(
                "id", id,
                "name", name,
                "email", email,
                "passwordHash", passwordHash,
                "passwordSalt", passwordSalt,
                "createdAt", createdAt);
    }

    Map<String, Object> toPublicMap() {
        return AppUtil.mapOf(
                "id", id,
                "name", name,
                "email", email,
                "createdAt", createdAt);
    }

    static User fromMap(Map<String, Object> map) {
        return new User(
                String.valueOf(map.get("id")),
                String.valueOf(map.get("name")),
                String.valueOf(map.get("email")),
                String.valueOf(map.get("passwordHash")),
                String.valueOf(map.get("passwordSalt")),
                ((Number) map.get("createdAt")).longValue());
    }
}

record Session(String token, String userId, long expiresAt) {
    boolean isExpired() {
        return expiresAt < Instant.now().toEpochMilli();
    }
}

record JournalEntry(
        String id,
        String userId,
        String title,
        String content,
        String mood,
        double sleepHours,
        int activityMinutes,
        long createdAt,
        String sentimentLabel,
        double sentimentScore,
        Map<String, Double> emotions,
        String dominantEmotion,
        double moodScore,
        String insight,
        String prompt,
        String nudge,
        String modelMode) {
    Map<String, Object> toStorageMap() {
        return AppUtil.mapOf(
                "id", id,
                "userId", userId,
                "title", title,
                "content", content,
                "mood", mood,
                "sleepHours", sleepHours,
                "activityMinutes", activityMinutes,
                "createdAt", createdAt,
                "sentimentLabel", sentimentLabel,
                "sentimentScore", sentimentScore,
                "emotions", emotions,
                "dominantEmotion", dominantEmotion,
                "moodScore", moodScore,
                "insight", insight,
                "prompt", prompt,
                "nudge", nudge,
                "modelMode", modelMode);
    }

    Map<String, Object> toClientMap() {
        return AppUtil.mapOf(
                "id", id,
                "title", title == null ? "" : title,
                "content", content,
                "mood", mood,
                "sleepHours", sleepHours,
                "activityMinutes", activityMinutes,
                "createdAt", createdAt,
                "createdLabel", AppUtil.DATE_FORMAT.format(Instant.ofEpochMilli(createdAt)),
                "sentimentLabel", sentimentLabel,
                "sentimentScore", AppUtil.round(sentimentScore),
                "emotions", emotions,
                "dominantEmotion", dominantEmotion,
                "moodScore", AppUtil.round(moodScore),
                "insight", insight,
                "prompt", prompt,
                "nudge", nudge,
                "modelMode", modelMode);
    }

    static JournalEntry fromMap(Map<String, Object> map) {
        Map<String, Double> emotions = new LinkedHashMap<>();
        Object emotionObject = map.get("emotions");
        if (emotionObject instanceof Map<?, ?> raw) {
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                Object score = entry.getValue();
                if (score instanceof Number number) {
                    emotions.put(String.valueOf(entry.getKey()), number.doubleValue());
                }
            }
        }
        return new JournalEntry(
                String.valueOf(map.get("id")),
                String.valueOf(map.get("userId")),
                String.valueOf(map.getOrDefault("title", "")),
                String.valueOf(map.get("content")),
                String.valueOf(map.get("mood")),
                ((Number) map.get("sleepHours")).doubleValue(),
                ((Number) map.get("activityMinutes")).intValue(),
                ((Number) map.get("createdAt")).longValue(),
                String.valueOf(map.get("sentimentLabel")),
                ((Number) map.get("sentimentScore")).doubleValue(),
                emotions,
                String.valueOf(map.get("dominantEmotion")),
                ((Number) map.get("moodScore")).doubleValue(),
                String.valueOf(map.get("insight")),
                String.valueOf(map.get("prompt")),
                String.valueOf(map.get("nudge")),
                String.valueOf(map.getOrDefault("modelMode", "Local heuristic fallback")));
    }
}

record WeeklyMoodEntry(
        String id,
        String userId,
        String dateKey,
        String mood,
        long createdAt,
        long updatedAt) {
    Map<String, Object> toStorageMap() {
        return AppUtil.mapOf(
                "id", id,
                "userId", userId,
                "dateKey", dateKey,
                "mood", mood,
                "createdAt", createdAt,
                "updatedAt", updatedAt);
    }

    Map<String, Object> toClientMap() {
        return AppUtil.mapOf(
                "id", id,
                "dateKey", dateKey,
                "mood", mood,
                "score", AppUtil.round(AppUtil.moodScoreForMood(mood)),
                "createdAt", createdAt,
                "updatedAt", updatedAt);
    }

    static WeeklyMoodEntry fromMap(Map<String, Object> map) {
        return new WeeklyMoodEntry(
                String.valueOf(map.get("id")),
                String.valueOf(map.get("userId")),
                String.valueOf(map.get("dateKey")),
                String.valueOf(map.get("mood")),
                ((Number) map.get("createdAt")).longValue(),
                ((Number) map.get("updatedAt")).longValue());
    }
}

record AnalysisResult(
        String sentimentLabel,
        double sentimentScore,
        Map<String, Double> emotions,
        String dominantEmotion,
        double moodScore,
        String insight,
        String prompt,
        String nudge,
        String modelMode) {
}

record MoodSuggestion(
        String mood,
        String sentimentLabel,
        String dominantEmotion,
        double confidence,
        String rationale,
        String modelMode) {
    Map<String, Object> toMap() {
        return AppUtil.mapOf(
                "mood", mood,
                "sentimentLabel", sentimentLabel,
                "dominantEmotion", dominantEmotion,
                "confidence", confidence,
                "rationale", rationale,
                "modelMode", modelMode);
    }
}

record SentimentResult(String label, double score, Map<String, Double> scores, String mode) {
}

record EmotionResult(String dominant, Map<String, Double> scores, String mode) {
}

final class Passwords {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 120_000;
    private static final int KEY_LENGTH = 256;

    private Passwords() {
    }

    static PasswordBundle hash(String password) {
        try {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] hash = factory.generateSecret(spec).getEncoded();
            return new PasswordBundle(Base64.getEncoder().encodeToString(hash), Base64.getEncoder().encodeToString(salt));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to hash password", exception);
        }
    }

    static boolean verify(String password, User user) {
        try {
            byte[] salt = Base64.getDecoder().decode(user.passwordSalt());
            KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] candidate = factory.generateSecret(spec).getEncoded();
            byte[] expected = Base64.getDecoder().decode(user.passwordHash());
            return MessageDigest.isEqual(candidate, expected);
        } catch (Exception exception) {
            return false;
        }
    }
}