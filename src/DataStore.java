import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

final class DataStore {
    private final Path storePath;
    private final Object lock = new Object();
    private final List<User> users = new ArrayList<>();
    private final List<JournalEntry> journals = new ArrayList<>();
    private final List<WeeklyMoodEntry> weeklyMoods = new ArrayList<>();

    DataStore(Path storePath) throws IOException {
        this.storePath = storePath;
        Files.createDirectories(storePath.getParent());
        load();
    }

    Optional<User> findUserByEmail(String email) {
        synchronized (lock) {
            return users.stream()
                    .filter(user -> user.email().equalsIgnoreCase(email))
                    .findFirst();
        }
    }

    Optional<User> findUserById(String id) {
        synchronized (lock) {
            return users.stream()
                    .filter(user -> Objects.equals(user.id(), id))
                    .findFirst();
        }
    }

    User addUser(String name, String email, PasswordBundle password) {
        synchronized (lock) {
            User user = new User(
                    AppUtil.randomId(),
                    name.trim(),
                    email.trim().toLowerCase(Locale.ENGLISH),
                    password.hash(),
                    password.salt(),
                    Instant.now().toEpochMilli());
            users.add(user);
            persist();
            return user;
        }
    }

    List<JournalEntry> listJournalsForUser(String userId) {
        synchronized (lock) {
            return journals.stream()
                    .filter(entry -> Objects.equals(entry.userId(), userId))
                    .toList();
        }
    }

    void addJournal(JournalEntry entry) {
        synchronized (lock) {
            journals.add(entry);
            persist();
        }
    }

    List<WeeklyMoodEntry> listWeeklyMoodsForUser(String userId) {
        synchronized (lock) {
            return weeklyMoods.stream()
                    .filter(entry -> Objects.equals(entry.userId(), userId))
                    .toList();
        }
    }

    void upsertWeeklyMoods(String userId, Map<String, String> moodsByDateKey) {
        synchronized (lock) {
            long now = Instant.now().toEpochMilli();
            for (Map.Entry<String, String> moodEntry : moodsByDateKey.entrySet()) {
                String normalizedMood = AppUtil.normalizeMood(moodEntry.getValue());
                String dateKey = moodEntry.getKey();
                WeeklyMoodEntry existing = weeklyMoods.stream()
                        .filter(entry -> Objects.equals(entry.userId(), userId) && Objects.equals(entry.dateKey(), dateKey))
                        .findFirst()
                        .orElse(null);
                if (existing != null) {
                    weeklyMoods.remove(existing);
                    weeklyMoods.add(new WeeklyMoodEntry(
                            existing.id(),
                            userId,
                            dateKey,
                            normalizedMood,
                            existing.createdAt(),
                            now));
                } else {
                    weeklyMoods.add(new WeeklyMoodEntry(
                            AppUtil.randomId(),
                            userId,
                            dateKey,
                            normalizedMood,
                            now,
                            now));
                }
            }
            persist();
        }
    }

    private void load() throws IOException {
        if (!Files.exists(storePath) || Files.size(storePath) == 0L) {
            seedDemoUser();
            persist();
            return;
        }
        String json = Files.readString(storePath, StandardCharsets.UTF_8);
        Object parsed = JsonUtil.parse(json);
        if (!(parsed instanceof Map<?, ?>)) {
            seedDemoUser();
            persist();
            return;
        }
        Map<String, Object> root = JsonUtil.asObject(parsed);
        Object usersValue = root.get("users");
        if (usersValue instanceof java.util.Collection<?> userList) {
            for (Object item : userList) {
                users.add(User.fromMap(JsonUtil.asObject(item)));
            }
        }
        Object journalsValue = root.get("journals");
        if (journalsValue instanceof java.util.Collection<?> journalList) {
            for (Object item : journalList) {
                journals.add(JournalEntry.fromMap(JsonUtil.asObject(item)));
            }
        }
        Object weeklyMoodsValue = root.get("weeklyMoods");
        if (weeklyMoodsValue instanceof java.util.Collection<?> weeklyMoodList) {
            for (Object item : weeklyMoodList) {
                weeklyMoods.add(WeeklyMoodEntry.fromMap(JsonUtil.asObject(item)));
            }
        }
        if (users.isEmpty()) {
            seedDemoUser();
            persist();
        }
    }

    private void seedDemoUser() {
        PasswordBundle password = Passwords.hash("MindMirror123!");
        users.add(new User(
                AppUtil.randomId(),
                "Demo User",
                "demo@mindmirror.ai",
                password.hash(),
                password.salt(),
                Instant.now().toEpochMilli()));
    }

    private void persist() {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("users", users.stream().map(User::toStorageMap).toList());
            root.put("journals", journals.stream().map(JournalEntry::toStorageMap).toList());
            root.put("weeklyMoods", weeklyMoods.stream().map(WeeklyMoodEntry::toStorageMap).toList());
            Files.writeString(storePath, JsonUtil.stringify(root), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to persist data store", exception);
        }
    }
}