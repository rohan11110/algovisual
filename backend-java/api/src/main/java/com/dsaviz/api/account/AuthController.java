package com.dsaviz.api.account;

import com.dsaviz.api.AlgotrackProperties;
import com.dsaviz.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class AuthController {

    public record RegisterRequest(String email, String username, String displayName, String password) {}

    /** @param login an email address or a username */
    public record LoginRequest(String login, String password) {}

    public record UpdateMeRequest(String displayName) {}

    /** @param user null when signed out */
    public record Session(Me user) {}

    public record Me(String email, String username, String displayName, Instant joinedAt) {
        static Me of(AuthUser u) {
            return new Me(u.email(), u.username(), u.displayName(), u.createdAt());
        }
    }

    static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
    static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9_-]{2,29}");
    static final Set<String> RESERVED = Set.of("admin", "api", "app", "login", "logout", "signup", "register", "settings",
            "profile", "profiles", "visualize", "visualizer", "u", "me", "root", "support", "help", "about", "algotrack",
            "questions", "contests", "leaderboard", "null", "undefined");

    /** BCrypt reads no further than this. */
    static final int MAX_PASSWORD_BYTES = 72;

    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final UserStore users;
    private final SessionStore sessions;
    private final CurrentUserResolver current;
    private final Throttle throttle;
    private final AlgotrackProperties.Session cfg;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(10);
    /** Compared against when the account does not exist, so both cases take as long. */
    private final String dummyHash = passwords.encode("not a real password");
    private final Clock clock = Clock.systemUTC();

    public AuthController(UserStore users, SessionStore sessions, CurrentUserResolver current, Throttle throttle,
            AlgotrackProperties props) {
        this.users = users;
        this.sessions = sessions;
        this.current = current;
        this.throttle = throttle;
        this.cfg = props.session();
    }

    @PostMapping("/auth/register")
    public ResponseEntity<Me> register(@RequestBody(required = false) RegisterRequest body, HttpServletRequest req) {
        if (body == null) throw bad("send email, username, displayName and password");
        String email = trim(body.email()).toLowerCase(Locale.ROOT);
        String username = trim(body.username()).toLowerCase(Locale.ROOT);
        String displayName = trim(body.displayName());
        String password = body.password() == null ? "" : body.password();

        if (email.length() > 254 || !EMAIL.matcher(email).matches()) throw bad("enter a valid email address");
        if (!USERNAME.matcher(username).matches()) {
            throw bad("username: 3–30 characters, lower-case letters, digits, _ or -, starting with a letter or digit");
        }
        if (RESERVED.contains(username)) throw conflict("username_taken", "that username is reserved; pick another");
        if (displayName.isEmpty()) displayName = username;
        if (displayName.length() > 60) throw bad("name: at most 60 characters");
        if (password.length() < 8) throw bad("password: at least 8 characters");
        if (tooLong(password)) {
            throw bad("password: too long; at most 72 characters, and letters with accents or emoji count as 2 to 4");
        }
        if (!throttle.tryAcquire("register:" + req.getRemoteAddr(), 10, Duration.ofHours(1))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests", "too many sign-ups from here; try later");
        }
        if (users.emailTaken(email)) throw conflict("email_taken", "an account with this email already exists; sign in instead");
        if (users.usernameTaken(username)) throw conflict("username_taken", "that username is taken; pick another");

        AuthUser user;
        try {
            user = users.create(email, username, displayName, passwords.encode(password), clock.instant());
        } catch (DuplicateKeyException e) {
            throw conflict("username_taken", "that email or username was just taken; try again");
        }
        return withSession(ResponseEntity.status(HttpStatus.CREATED), user);
    }

    @PostMapping("/auth/login")
    public ResponseEntity<Me> login(@RequestBody(required = false) LoginRequest body, HttpServletRequest req) {
        if (body == null || body.login() == null || body.password() == null) throw bad("send login and password");
        String login = body.login().trim().toLowerCase(Locale.ROOT);
        String accountKey = "login:" + login;
        String addressKey = "login-ip:" + req.getRemoteAddr();
        // Counted before the password is checked, which is slow: guesses sent all at once would
        // otherwise pass the limit together. A correct password takes its hits back.
        if (!throttle.tryAcquire(addressKey, 50, WINDOW)) throw tooManySignIns();
        if (!throttle.tryAcquire(accountKey, 10, WINDOW)) {
            throttle.release(addressKey);
            throw tooManySignIns();
        }
        Optional<UserStore.Row> row = login.contains("@") ? users.byEmail(login) : users.byUsernameWithHash(login);
        boolean ok = passwords.matches(body.password(), row.map(UserStore.Row::passwordHash).orElse(dummyHash)) && row.isPresent()
                && !tooLong(body.password()); // BCrypt would ignore the rest and accept it
        if (!ok) throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "wrong email/username or password");
        throttle.release(addressKey);
        throttle.reset(accountKey);
        return withSession(ResponseEntity.ok(), row.get().user());
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(HttpServletRequest req) {
        current.token(req).ifPresent(sessions::delete);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    /** Who is signed in; answers 200 either way, so a signed-out page load logs no error. */
    @GetMapping("/auth/session")
    public Session session(HttpServletRequest req) {
        return new Session(current.current(req).map(Me::of).orElse(null));
    }

    @GetMapping("/me")
    public Me me(AuthUser user) {
        return Me.of(user);
    }

    @PatchMapping("/me")
    public Me updateMe(AuthUser user, @RequestBody(required = false) UpdateMeRequest body) {
        String name = body == null ? "" : trim(body.displayName());
        if (name.isEmpty() || name.length() > 60) throw bad("name: 1–60 characters");
        users.updateDisplayName(user.id(), name);
        return new Me(user.email(), user.username(), name, user.createdAt());
    }

    private ResponseEntity<Me> withSession(ResponseEntity.BodyBuilder res, AuthUser user) {
        String token = sessions.create(user.id(), cfg.ttl(), clock.instant());
        return res.header(HttpHeaders.SET_COOKIE, cookie(token, cfg.ttl()).toString()).body(Me.of(user));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(cfg.cookieName(), value)
                .httpOnly(true)
                .secure(cfg.secureCookie())
                .sameSite("Lax")
                .path("/api")
                .maxAge(maxAge)
                .build();
    }

    private static String trim(String s) {
        return s == null ? "" : s.strip();
    }

    private static boolean tooLong(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }

    private static ApiException tooManySignIns() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests",
                "too many failed sign-ins; wait 15 minutes and try again");
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", message);
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
