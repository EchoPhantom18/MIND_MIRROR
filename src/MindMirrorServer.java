import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MindMirrorServer {
    private final int port;
    private final Path publicDir;
    private final DataStore dataStore;
    private final AuthService authService;
    private final AnalysisService analysisService;
    private final WeeklyMoodService weeklyMoodService;
    private final ExecutorService executor;

    private ServerSocket serverSocket;

    public MindMirrorServer(int port, Path publicDir, Path dataDir) throws IOException {
        this.port = port;
        this.publicDir = publicDir;
        this.dataStore = new DataStore(dataDir.resolve("store.json"));
        this.authService = new AuthService(this.dataStore);
        this.analysisService = new AnalysisService(new ModelGateway());
        this.weeklyMoodService = new WeeklyMoodService();
        this.executor = Executors.newCachedThreadPool();
    }

    public void start() throws IOException {
        this.serverSocket = new ServerSocket(port);
        Thread acceptThread = new Thread(this::acceptLoop, "mind-mirror-accept-loop");
        acceptThread.setDaemon(false);
        acceptThread.start();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                executor.submit(() -> handleSocket(socket));
            } catch (IOException exception) {
                if (!serverSocket.isClosed()) {
                    exception.printStackTrace();
                }
            }
        }
    }

    private void handleSocket(Socket socket) {
        try (socket) {
            socket.setSoTimeout(10000);
            RequestData request = readRequest(socket.getInputStream());
            if (request == null) {
                return;
            }
            ResponseData response = route(request);
            writeResponse(socket.getOutputStream(), response);
        } catch (ApiException exception) {
            try {
                writeResponse(socket.getOutputStream(), jsonResponse(exception.statusCode(), AppUtil.mapOf("error", exception.getMessage())));
            } catch (Exception ignored) {
            }
        } catch (SocketTimeoutException ignored) {
        } catch (Exception exception) {
            exception.printStackTrace();
            try {
                writeResponse(socket.getOutputStream(), jsonResponse(500, AppUtil.mapOf("error", "Mind Mirror hit an unexpected error.")));
            } catch (Exception ignored) {
            }
        }
    }

    private ResponseData route(RequestData request) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.method())) {
            return new ResponseData(204, "text/plain; charset=utf-8", new byte[0]);
        }

        String path = normalizePath(request.path());
        if (path.startsWith("/api/")) {
            return handleApi(request, path);
        }
        return serveStatic(path);
    }

    private ResponseData handleApi(RequestData request, String path) throws IOException {
        String method = request.method().toUpperCase(Locale.ENGLISH);
        switch (path) {
            case "/api/config" -> {
                ensureMethod(method, "GET");
                return jsonResponse(200, AppUtil.mapOf(
                        "models", List.of(
                                "cardiffnlp/twitter-roberta-base-sentiment",
                                "j-hartmann/emotion-english-distilroberta-base"),
                        "hasHuggingFaceToken", analysisService.hasLiveModels(),
                        "demoEmail", "demo@mindmirror.ai",
                        "demoPassword", "MindMirror123!"));
            }
            case "/api/auth/register" -> {
                ensureMethod(method, "POST");
                Map<String, Object> body = readJsonObject(request.body());
                return jsonResponse(201, authService.register(requireText(body, "name"), requireText(body, "email"), requireText(body, "password")));
            }
            case "/api/auth/login" -> {
                ensureMethod(method, "POST");
                Map<String, Object> body = readJsonObject(request.body());
                return jsonResponse(200, authService.login(requireText(body, "email"), requireText(body, "password")));
            }
            case "/api/auth/me" -> {
                ensureMethod(method, "GET");
                Session session = requireSession(request);
                User user = dataStore.findUserById(session.userId())
                        .orElseThrow(() -> new ApiException(401, "Session user no longer exists."));
                return jsonResponse(200, AppUtil.mapOf("user", user.toPublicMap()));
            }
            case "/api/auth/logout" -> {
                ensureMethod(method, "POST");
                extractToken(request).ifPresent(authService::logout);
                return jsonResponse(200, AppUtil.mapOf("ok", true));
            }
            case "/api/journals" -> {
                Session session = requireSession(request);
                if ("GET".equals(method)) {
                    List<Map<String, Object>> payload = dataStore.listJournalsForUser(session.userId()).stream()
                            .sorted(Comparator.comparingLong(JournalEntry::createdAt).reversed())
                            .map(JournalEntry::toClientMap)
                            .toList();
                    return jsonResponse(200, AppUtil.mapOf("journals", payload));
                }
                if ("POST".equals(method)) {
                    Map<String, Object> body = readJsonObject(request.body());
                    String content = requireText(body, "content");
                    String title = text(body, "title");
                    double sleepHours = number(body, "sleepHours", 0.0);
                    int activityMinutes = (int) Math.round(number(body, "activityMinutes", 0.0));
                    List<JournalEntry> existing = dataStore.listJournalsForUser(session.userId()).stream()
                            .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                            .toList();
                    String requestedMood = text(body, "mood");
                    String mood = requestedMood == null || requestedMood.isBlank() || "auto".equalsIgnoreCase(requestedMood)
                            ? analysisService.suggestMood(content, sleepHours, activityMinutes, existing).mood()
                            : AppUtil.normalizeMood(requestedMood);
                    AnalysisResult analysis = analysisService.analyze(content, mood, sleepHours, activityMinutes, existing);
                    JournalEntry entry = new JournalEntry(
                            AppUtil.randomId(),
                            session.userId(),
                            title,
                            content,
                            AppUtil.normalizeMood(mood),
                            sleepHours,
                            activityMinutes,
                            Instant.now().toEpochMilli(),
                            analysis.sentimentLabel(),
                            analysis.sentimentScore(),
                            analysis.emotions(),
                            analysis.dominantEmotion(),
                            analysis.moodScore(),
                            analysis.insight(),
                            analysis.prompt(),
                            analysis.nudge(),
                            analysis.modelMode());
                    dataStore.addJournal(entry);
                    return jsonResponse(201, AppUtil.mapOf("entry", entry.toClientMap()));
                }
                throw new ApiException(405, "Unsupported method for journals.");
            }
            case "/api/journals/mood-suggestion" -> {
                ensureMethod(method, "POST");
                Session session = requireSession(request);
                Map<String, Object> body = readJsonObject(request.body());
                String content = requireText(body, "content");
                double sleepHours = number(body, "sleepHours", 0.0);
                int activityMinutes = (int) Math.round(number(body, "activityMinutes", 0.0));
                List<JournalEntry> existing = dataStore.listJournalsForUser(session.userId()).stream()
                        .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                        .toList();
                MoodSuggestion suggestion = analysisService.suggestMood(content, sleepHours, activityMinutes, existing);
                return jsonResponse(200, AppUtil.mapOf("suggestion", suggestion.toMap()));
            }
            case "/api/weekly-moods" -> {
                Session session = requireSession(request);
                if ("GET".equals(method)) {
                    List<WeeklyMoodEntry> weeklyMoods = dataStore.listWeeklyMoodsForUser(session.userId());
                    List<JournalEntry> entries = dataStore.listJournalsForUser(session.userId()).stream()
                            .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                            .toList();
                    return jsonResponse(200, AppUtil.mapOf("weeklyMood", weeklyMoodService.buildPayload(weeklyMoods, entries)));
                }
                if ("POST".equals(method)) {
                    Map<String, Object> body = readJsonObject(request.body());
                    Map<String, String> updates = parseWeeklyMoodUpdates(body);
                    if (updates.isEmpty()) {
                        throw new ApiException(400, "Provide at least one weekly mood entry to save.");
                    }
                    dataStore.upsertWeeklyMoods(session.userId(), updates);
                    List<WeeklyMoodEntry> weeklyMoods = dataStore.listWeeklyMoodsForUser(session.userId());
                    List<JournalEntry> entries = dataStore.listJournalsForUser(session.userId()).stream()
                            .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                            .toList();
                    return jsonResponse(200, AppUtil.mapOf("weeklyMood", weeklyMoodService.buildPayload(weeklyMoods, entries)));
                }
                throw new ApiException(405, "Unsupported method for weekly moods.");
            }
            case "/api/dashboard" -> {
                ensureMethod(method, "GET");
                Session session = requireSession(request);
                List<JournalEntry> entries = dataStore.listJournalsForUser(session.userId()).stream()
                        .sorted(Comparator.comparingLong(JournalEntry::createdAt))
                        .toList();
                List<WeeklyMoodEntry> weeklyMoods = dataStore.listWeeklyMoodsForUser(session.userId());
                Map<String, Object> dashboard = analysisService.buildDashboard(entries);
                Map<String, Object> weeklyMoodPayload = weeklyMoodService.buildPayload(weeklyMoods, entries);
                dashboard.put("weeklyMood", weeklyMoodPayload);
                dashboard.put("weeklySummary", weeklyMoodPayload.get("summary"));
                dashboard.put("weeklySummaryPills", weeklyMoodPayload.get("chips"));
                return jsonResponse(200, dashboard);
            }
            default -> throw new ApiException(404, "Unknown API route.");
        }
    }

    private ResponseData serveStatic(String path) throws IOException {
        String requested = "/".equals(path) ? "index.html" : path.substring(1);
        Path file = publicDir.resolve(requested).normalize();
        if (!file.startsWith(publicDir)) {
            throw new ApiException(403, "Forbidden path.");
        }
        if (!Files.exists(file) || Files.isDirectory(file)) {
            file = publicDir.resolve("index.html");
        }
        return new ResponseData(200, detectContentType(file.getFileName().toString()), Files.readAllBytes(file));
    }

    private Session requireSession(RequestData request) {
        String token = extractToken(request).orElseThrow(() -> new ApiException(401, "Login required."));
        return authService.getSession(token)
                .orElseThrow(() -> new ApiException(401, "Session expired. Please log in again."));
    }

    private Optional<String> extractToken(RequestData request) {
        String header = request.headers().get("authorization");
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        if (header.toLowerCase(Locale.ENGLISH).startsWith("bearer ")) {
            return Optional.of(header.substring(7).trim());
        }
        return Optional.of(header.trim());
    }

    private Map<String, Object> readJsonObject(byte[] body) {
        if (body == null || body.length == 0) {
            return new LinkedHashMap<>();
        }
        String json = new String(body, StandardCharsets.UTF_8);
        return JsonUtil.asObject(JsonUtil.parse(json));
    }

    private ResponseData jsonResponse(int statusCode, Object payload) {
        byte[] bytes = JsonUtil.stringify(payload).getBytes(StandardCharsets.UTF_8);
        return new ResponseData(statusCode, "application/json; charset=utf-8", bytes);
    }

    private void writeResponse(OutputStream output, ResponseData response) throws IOException {
        byte[] body = response.body() == null ? new byte[0] : response.body();
        StringBuilder builder = new StringBuilder();
        builder.append("HTTP/1.1 ").append(response.statusCode()).append(' ').append(statusText(response.statusCode())).append("\r\n");
        builder.append("Content-Type: ").append(response.contentType()).append("\r\n");
        builder.append("Content-Length: ").append(body.length).append("\r\n");
        builder.append("Connection: close\r\n");
        builder.append("Access-Control-Allow-Origin: *\r\n");
        builder.append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n");
        builder.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
        builder.append("Referrer-Policy: strict-origin-when-cross-origin\r\n");
        builder.append("X-Content-Type-Options: nosniff\r\n");
        builder.append("\r\n");
        output.write(builder.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (body.length > 0) {
            output.write(body);
        }
        output.flush();
    }

    private RequestData readRequest(InputStream input) throws IOException {
        ByteArrayOutputStream headerBuffer = new ByteArrayOutputStream();
        int matchState = 0;
        while (true) {
            int value = input.read();
            if (value == -1) {
                return null;
            }
            headerBuffer.write(value);
            matchState = switch (matchState) {
                case 0 -> value == '\r' ? 1 : 0;
                case 1 -> value == '\n' ? 2 : 0;
                case 2 -> value == '\r' ? 3 : 0;
                case 3 -> value == '\n' ? 4 : 0;
                default -> 0;
            };
            if (matchState == 4) {
                break;
            }
            if (headerBuffer.size() > 64 * 1024) {
                throw new ApiException(413, "Request headers are too large.");
            }
        }

        String headerText = headerBuffer.toString(StandardCharsets.ISO_8859_1);
        int headerEnd = headerText.indexOf("\r\n\r\n");
        if (headerEnd < 0) {
            throw new ApiException(400, "Malformed HTTP request.");
        }
        String[] lines = headerText.substring(0, headerEnd).split("\r\n");
        if (lines.length == 0) {
            throw new ApiException(400, "Malformed HTTP request.");
        }
        String[] requestLine = lines[0].split(" ");
        if (requestLine.length < 2) {
            throw new ApiException(400, "Malformed request line.");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (int index = 1; index < lines.length; index++) {
            int separator = lines[index].indexOf(':');
            if (separator <= 0) {
                continue;
            }
            String name = lines[index].substring(0, separator).trim().toLowerCase(Locale.ENGLISH);
            String value = lines[index].substring(separator + 1).trim();
            headers.put(name, value);
        }
        int contentLength = 0;
        if (headers.containsKey("content-length")) {
            try {
                contentLength = Integer.parseInt(headers.get("content-length"));
            } catch (NumberFormatException exception) {
                throw new ApiException(400, "Invalid content length.");
            }
        }
        byte[] body = contentLength > 0 ? input.readNBytes(contentLength) : new byte[0];
        return new RequestData(requestLine[0], requestLine[1], headers, body);
    }

    private void ensureMethod(String actualMethod, String expectedMethod) {
        if (!expectedMethod.equals(actualMethod)) {
            throw new ApiException(405, "Expected " + expectedMethod + " request.");
        }
    }

    private String normalizePath(String rawPath) {
        try {
            URI uri = URI.create(rawPath);
            String path = uri.getPath();
            return path == null || path.isBlank() ? "/" : path;
        } catch (IllegalArgumentException exception) {
            return "/";
        }
    }

    private String detectContentType(String filename) {
        String lowered = filename.toLowerCase(Locale.ENGLISH);
        if (lowered.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (lowered.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (lowered.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (lowered.endsWith(".json")) {
            return "application/json; charset=utf-8";
        }
        if (lowered.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lowered.endsWith(".png")) {
            return "image/png";
        }
        return "text/plain; charset=utf-8";
    }

    private String requireText(Map<String, Object> body, String key) {
        String value = text(body, key);
        if (value == null || value.isBlank()) {
            throw new ApiException(400, "Missing field: " + key);
        }
        return value;
    }

    private String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value).trim();
    }

    private double number(Map<String, Object> body, String key, double fallback) {
        Object value = body.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private Map<String, String> parseWeeklyMoodUpdates(Map<String, Object> body) {
        Object entriesValue = body.get("entries");
        if (!(entriesValue instanceof Collection<?> rawEntries)) {
            return new LinkedHashMap<>();
        }
        Map<String, String> updates = new LinkedHashMap<>();
        for (Object item : rawEntries) {
            Map<String, Object> entry = JsonUtil.asObject(item);
            String dayKey = requireText(entry, "dayKey");
            String mood = AppUtil.normalizeMood(requireText(entry, "mood"));
            updates.put(dayKey, mood);
        }
        return updates;
    }

    private String statusText(int statusCode) {
        return switch (statusCode) {
            case 200 -> "OK";
            case 201 -> "Created";
            case 204 -> "No Content";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 413 -> "Payload Too Large";
            default -> "Internal Server Error";
        };
    }

    private record RequestData(String method, String path, Map<String, String> headers, byte[] body) {
    }

    private record ResponseData(int statusCode, String contentType, byte[] body) {
    }
}