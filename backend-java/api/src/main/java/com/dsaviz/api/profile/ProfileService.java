package com.dsaviz.api.profile;

import com.dsaviz.api.AlgotrackProperties;
import com.dsaviz.api.ApiException;
import com.dsaviz.api.account.AuthUser;
import com.dsaviz.api.account.Throttle;
import com.dsaviz.api.account.UserStore;
import com.dsaviz.api.stats.FetchException;
import com.dsaviz.api.stats.PlatformStats;
import com.dsaviz.api.stats.StatsFetcher;
import com.dsaviz.api.tracker.ProgressService;
import com.dsaviz.trace.Json;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

/** Linking coding-platform handles to an account and keeping their stats fresh. */
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    /** One linked platform as the browser sees it. */
    public record PlatformView(String platform, String handle, Instant syncedAt, String syncError, PlatformStats stats) {}

    public record ProfileView(String username, String displayName, Instant joinedAt, List<String> supportedPlatforms,
            List<PlatformView> platforms) {}

    private final UserStore users;
    private final PlatformAccountStore accounts;
    private final Map<String, StatsFetcher> fetchers = new LinkedHashMap<>();
    private final Throttle throttle;
    private final ProgressService progress;
    private final AlgotrackProperties.Sync cfg;
    private final Clock clock = Clock.systemUTC();
    /** Background refreshes of stale profiles; at most one per account at a time. */
    private final ExecutorService background = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().name("profile-sync-", 0).factory());
    private final Set<String> refreshing = ConcurrentHashMap.newKeySet();

    public ProfileService(UserStore users, PlatformAccountStore accounts, List<StatsFetcher> fetchers, Throttle throttle,
            ProgressService progress, AlgotrackProperties props) {
        this.progress = progress;
        this.users = users;
        this.accounts = accounts;
        for (String p : List.of("leetcode", "codeforces")) {
            fetchers.stream().filter(f -> f.platform().equals(p)).findFirst().ifPresent(f -> this.fetchers.put(p, f));
        }
        this.throttle = throttle;
        this.cfg = props.sync();
    }

    @PreDestroy
    void stop() {
        background.shutdownNow();
    }

    public ProfileView profile(String username) {
        AuthUser user = users.byUsername(username.toLowerCase(java.util.Locale.ROOT))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "no AlgoTrack user named \"" + username + "\""));
        List<PlatformAccountStore.Account> linked = accounts.forUser(user.id());
        Instant now = clock.instant();
        for (PlatformAccountStore.Account a : linked) {
            if (a.syncedAt() == null || a.syncedAt().plus(cfg.staleAfter()).isBefore(now)) refreshInBackground(a);
        }
        return new ProfileView(user.username(), user.displayName(), user.createdAt(), List.copyOf(fetchers.keySet()),
                linked.stream().map(ProfileService::view).toList());
    }

    /** Fetches the handle's stats now; the handle is linked only if it exists. */
    public PlatformView link(AuthUser user, String platform, String rawHandle) {
        StatsFetcher fetcher = fetcher(platform);
        String handle = rawHandle == null ? "" : rawHandle.strip();
        if (handle.startsWith("@")) handle = handle.substring(1);
        if (!fetcher.handlePattern().matcher(handle).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_handle", "that is not a valid " + label(platform) + " username");
        }
        if (!throttle.tryAcquire("link:" + user.id(), 20, Duration.ofHours(1))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests", "too many changes; try again later");
        }
        PlatformStats stats = fetch(fetcher, handle);
        saveStats(user.id(), platform, stats);
        return view(accounts.get(user.id(), platform).orElseThrow());
    }

    public PlatformView refresh(AuthUser user, String platform) {
        StatsFetcher fetcher = fetcher(platform);
        PlatformAccountStore.Account a = accounts.get(user.id(), platform)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_linked", label(platform) + " is not linked"));
        Instant now = clock.instant();
        if (a.syncedAt() != null && a.syncedAt().plus(cfg.minRefreshInterval()).isAfter(now)) {
            long wait = Duration.between(now, a.syncedAt().plus(cfg.minRefreshInterval())).toSeconds() + 1;
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests",
                    "refreshed a moment ago; try again in " + wait + " s");
        }
        try {
            PlatformStats stats = fetcher.fetch(a.handle());
            saveStats(user.id(), platform, stats);
        } catch (FetchException e) {
            accounts.saveError(user.id(), platform, e.getMessage(), now);
            throw asApiError(e, platform);
        }
        return view(accounts.get(user.id(), platform).orElseThrow());
    }

    public void unlink(AuthUser user, String platform) {
        fetcher(platform);
        if (!accounts.delete(user.id(), platform)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_linked", label(platform) + " is not linked");
        }
    }

    private void refreshInBackground(PlatformAccountStore.Account a) {
        StatsFetcher fetcher = fetchers.get(a.platform());
        String key = a.userId() + "/" + a.platform();
        if (fetcher == null || !refreshing.add(key)) return;
        background.execute(() -> {
            try {
                PlatformStats stats = fetcher.fetch(a.handle());
                saveStats(a.userId(), a.platform(), stats);
            } catch (FetchException e) {
                accounts.saveError(a.userId(), a.platform(), e.getMessage(), clock.instant());
            } catch (RuntimeException e) {
                log.warn("background sync of {} failed", key, e);
            } finally {
                refreshing.remove(key);
            }
        });
    }

    /** Stores fresh stats and ticks off tracker problems the platform reports as recently accepted. */
    private void saveStats(UUID userId, String platform, PlatformStats stats) {
        accounts.save(userId, platform, stats.handle(), Json.MAPPER.writeValueAsString(stats), stats.fetchedAt());
        progress.recordAccepted(userId, stats.recentAccepted());
    }

    private PlatformStats fetch(StatsFetcher fetcher, String handle) {
        try {
            return fetcher.fetch(handle);
        } catch (FetchException e) {
            throw asApiError(e, fetcher.platform());
        }
    }

    private StatsFetcher fetcher(String platform) {
        StatsFetcher f = fetchers.get(platform);
        if (f == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "unknown_platform", "supported platforms: " + String.join(", ", fetchers.keySet()));
        }
        return f;
    }

    private static ApiException asApiError(FetchException e, String platform) {
        return e.reason() == FetchException.Reason.NOT_FOUND
                ? new ApiException(HttpStatus.NOT_FOUND, "handle_not_found", e.getMessage())
                : new ApiException(HttpStatus.BAD_GATEWAY, "platform_unavailable", e.getMessage());
    }

    static String label(String platform) {
        return switch (platform) {
            case "leetcode" -> "LeetCode";
            case "codeforces" -> "Codeforces";
            default -> platform;
        };
    }

    private static PlatformView view(PlatformAccountStore.Account a) {
        PlatformStats stats = null;
        if (a.stats() != null) {
            try {
                stats = Json.MAPPER.readValue(a.stats(), PlatformStats.class);
            } catch (JacksonException e) {
                log.warn("unreadable stats for {}/{}", a.userId(), a.platform());
            }
        }
        return new PlatformView(a.platform(), a.handle(), a.syncedAt(), a.syncError(), stats);
    }

    /** For tests. */
    boolean isRefreshing(UUID userId, String platform) {
        return refreshing.contains(userId + "/" + platform);
    }
}
