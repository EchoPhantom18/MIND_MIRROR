import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ModelGateway {
    private static final String SENTIMENT_MODEL = "cardiffnlp/twitter-roberta-base-sentiment";
    private static final String EMOTION_MODEL = "j-hartmann/emotion-english-distilroberta-base";

    private final String token = System.getenv().getOrDefault("HUGGING_FACE_TOKEN", "");

    boolean hasLiveModels() {
        return token != null && !token.isBlank();
    }

    SentimentResult analyzeSentiment(String text) {
        if (hasLiveModels()) {
            try {
                List<Map<String, Object>> scores = invokeModel(SENTIMENT_MODEL, text);
                return parseSentiment(scores, "Hugging Face live models");
            } catch (Exception ignored) {
            }
        }
        return heuristicSentiment(text);
    }

    EmotionResult analyzeEmotion(String text) {
        if (hasLiveModels()) {
            try {
                List<Map<String, Object>> scores = invokeModel(EMOTION_MODEL, text);
                return parseEmotion(scores, "Hugging Face live models");
            } catch (Exception ignored) {
            }
        }
        return heuristicEmotion(text);
    }

    private List<Map<String, Object>> invokeModel(String model, String text) throws Exception {
        URL url = new URL("https://api-inference.huggingface.co/models/" + model);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(40000);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Content-Type", "application/json");

        byte[] body = JsonUtil.stringify(AppUtil.mapOf(
                "inputs", text,
                "options", AppUtil.mapOf("wait_for_model", true)))
                .getBytes(StandardCharsets.UTF_8);

        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        int statusCode = connection.getResponseCode();
        InputStream stream = statusCode >= 300 ? connection.getErrorStream() : connection.getInputStream();
        String responseBody = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        if (statusCode >= 300) {
            throw new IllegalStateException("Model request failed with " + statusCode + ": " + responseBody);
        }

        Object parsed = JsonUtil.parse(responseBody);
        if (parsed instanceof Map<?, ?> map && map.containsKey("error")) {
            throw new IllegalStateException(String.valueOf(map.get("error")));
        }
        if (parsed instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof List<?>) {
            parsed = list.get(0);
        }
        if (!(parsed instanceof List<?> list)) {
            throw new IllegalStateException("Unexpected model response");
        }
        List<Map<String, Object>> scores = new ArrayList<>();
        for (Object item : list) {
            scores.add(JsonUtil.asObject(item));
        }
        return scores;
    }

    private SentimentResult parseSentiment(List<Map<String, Object>> scores, String mode) {
        Map<String, Double> normalized = new LinkedHashMap<>();
        normalized.put("positive", 0.0);
        normalized.put("neutral", 0.0);
        normalized.put("negative", 0.0);
        String topLabel = "neutral";
        double topScore = 0.0;
        for (Map<String, Object> score : scores) {
            String label = normalizeSentimentLabel(String.valueOf(score.get("label")));
            double value = score.get("score") instanceof Number number ? number.doubleValue() : 0.0;
            normalized.put(label, value);
            if (value > topScore) {
                topScore = value;
                topLabel = label;
            }
        }
        return new SentimentResult(topLabel, AppUtil.round(topScore), normalized, mode);
    }

    private EmotionResult parseEmotion(List<Map<String, Object>> scores, String mode) {
        Map<String, Double> normalized = new LinkedHashMap<>();
        for (String emotion : List.of("joy", "sadness", "anger", "fear", "disgust", "surprise", "neutral")) {
            normalized.put(emotion, 0.0);
        }
        String topLabel = "neutral";
        double topScore = 0.0;
        for (Map<String, Object> score : scores) {
            String label = String.valueOf(score.get("label")).trim().toLowerCase(Locale.ENGLISH);
            double value = score.get("score") instanceof Number number ? number.doubleValue() : 0.0;
            if (!normalized.containsKey(label)) {
                continue;
            }
            normalized.put(label, value);
            if (value > topScore) {
                topScore = value;
                topLabel = label;
            }
        }
        return new EmotionResult(topLabel, normalized, mode);
    }

    private SentimentResult heuristicSentiment(String text) {
        String lowered = text.toLowerCase(Locale.ENGLISH);
        int positiveHits = countMatches(lowered, List.of(
                "calm", "grateful", "good", "better", "hopeful", "productive", "excited", "joy", "happy", "clear", "stable", "relieved"));
        int negativeHits = countMatches(lowered, List.of(
                "tired", "sad", "angry", "anxious", "overwhelmed", "stressed", "upset", "lonely", "ashamed", "drained", "panic", "frustrated"));
        String label;
        double score;
        if (positiveHits > negativeHits) {
            label = "positive";
            score = AppUtil.clamp(0.55 + ((positiveHits - negativeHits) * 0.08), 0.55, 0.95);
        } else if (negativeHits > positiveHits) {
            label = "negative";
            score = AppUtil.clamp(0.55 + ((negativeHits - positiveHits) * 0.08), 0.55, 0.95);
        } else {
            label = "neutral";
            score = 0.58;
        }
        Map<String, Double> scores = new LinkedHashMap<>();
        scores.put("positive", label.equals("positive") ? score : 0.22);
        scores.put("neutral", label.equals("neutral") ? score : 0.24);
        scores.put("negative", label.equals("negative") ? score : 0.22);
        return new SentimentResult(label, AppUtil.round(score), scores, "Local heuristic fallback");
    }

    private EmotionResult heuristicEmotion(String text) {
        String lowered = text.toLowerCase(Locale.ENGLISH);
        Map<String, List<String>> lexicon = new LinkedHashMap<>();
        lexicon.put("joy", List.of("joy", "happy", "grateful", "peaceful", "excited", "hopeful", "proud", "relieved", "content"));
        lexicon.put("sadness", List.of("sad", "down", "empty", "cry", "lonely", "hurt", "grief", "tired", "heavy"));
        lexicon.put("anger", List.of("angry", "annoyed", "frustrated", "resentful", "irritated", "mad", "rage"));
        lexicon.put("fear", List.of("afraid", "fear", "worried", "anxious", "panic", "nervous", "uncertain"));
        lexicon.put("disgust", List.of("disgusted", "gross", "repulsed", "off", "drained", "avoid", "sick"));
        lexicon.put("surprise", List.of("surprised", "unexpected", "suddenly", "shocked", "wow", "curious"));
        Map<String, Double> scores = new LinkedHashMap<>();
        double total = 0.0;
        for (Map.Entry<String, List<String>> entry : lexicon.entrySet()) {
            double hits = countMatches(lowered, entry.getValue());
            double score = Math.max(0.05, hits * 0.22);
            scores.put(entry.getKey(), score);
            total += score;
        }
        scores.put("neutral", total < 0.35 ? 0.6 : 0.12);
        String topLabel = "neutral";
        double topScore = 0.0;
        for (Map.Entry<String, Double> entry : scores.entrySet()) {
            if (entry.getValue() > topScore) {
                topScore = entry.getValue();
                topLabel = entry.getKey();
            }
        }
        return new EmotionResult(topLabel, scores, "Local heuristic fallback");
    }

    private String normalizeSentimentLabel(String label) {
        String lowered = label.trim().toLowerCase(Locale.ENGLISH);
        return switch (lowered) {
            case "label_0", "negative" -> "negative";
            case "label_1", "neutral" -> "neutral";
            case "label_2", "positive" -> "positive";
            default -> "neutral";
        };
    }

    private int countMatches(String text, List<String> words) {
        int matches = 0;
        for (String word : words) {
            if (text.contains(word)) {
                matches++;
            }
        }
        return matches;
    }
}