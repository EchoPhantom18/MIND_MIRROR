import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

final class AuthService {
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}$", Pattern.CASE_INSENSITIVE);

    private final DataStore dataStore;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    AuthService(DataStore dataStore) {
        this.dataStore = dataStore;
    }

    Map<String, Object> register(String name, String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        if (name == null || name.isBlank() || name.trim().length() < 2) {
            throw new ApiException(400, "Name should be at least 2 characters.");
        }
        validateEmail(normalizedEmail);
        validatePassword(password);
        if (dataStore.findUserByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(409, "That email is already registered.");
        }
        User user = dataStore.addUser(name, normalizedEmail, Passwords.hash(password));
        return issueSession(user);
    }

    Map<String, Object> login(String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        User user = dataStore.findUserByEmail(normalizedEmail)
                .orElseThrow(() -> new ApiException(401, "Invalid email or password."));
        if (!Passwords.verify(password, user)) {
            throw new ApiException(401, "Invalid email or password.");
        }
        return issueSession(user);
    }

    Optional<Session> getSession(String token) {
        Session session = sessions.get(token);
        if (session == null) {
            return Optional.empty();
        }
        if (session.isExpired()) {
            sessions.remove(token);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    void logout(String token) {
        sessions.remove(token);
    }

    private Map<String, Object> issueSession(User user) {
        String token = AppUtil.randomId() + "-" + AppUtil.randomId();
        Session session = new Session(token, user.id(), Instant.now().plus(Duration.ofDays(7)).toEpochMilli());
        sessions.put(token, session);
        return AppUtil.mapOf("token", token, "user", user.toPublicMap());
    }

    private static void validateEmail(String email) {
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new ApiException(400, "Please enter a valid email address.");
        }
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 8) {
            throw new ApiException(400, "Password should be at least 8 characters.");
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ENGLISH);
    }
}
