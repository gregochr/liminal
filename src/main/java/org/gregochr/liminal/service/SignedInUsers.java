package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Whether a signed token still names a stored user. A token outlives the database it was made for, and ids start again
 * from one, so the id alone could be somebody else's by now. Only a definite answer refuses: a database that is down or
 * slow lets the signed token through, so that Stop still works from a phone that is signed in.
 */
@Component
@Slf4j
public class SignedInUsers {

    /** How long the database is waited for. */
    static final Duration PATIENCE = Duration.ofSeconds(1);

    /** How long a yes is believed without asking again. */
    static final Duration BELIEVED = Duration.ofSeconds(30);

    private record Known(String username, Instant until) {
    }

    private final UserRepository users;
    private final Executor executor;
    private final Clock clock;
    private final Duration databaseWait;
    private final Map<Long, Known> known = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<Optional<String>>> reading = new ConcurrentHashMap<>();

    /** Makes it. */
    @Autowired
    public SignedInUsers(UserRepository users, Executor backgroundExecutor, Clock clock) {
        this(users, backgroundExecutor, clock, PATIENCE);
    }

    /** Makes it with a wait of its own, for tests. */
    public SignedInUsers(UserRepository users, Executor executor, Clock clock, Duration patience) {
        this.users = users;
        this.executor = executor;
        this.clock = clock;
        this.databaseWait = patience;
    }

    /**
     * Whether the user of this id may still be the one of this name.
     *
     * @return false only if the database said that there is no such user, or that it has another name
     */
    public boolean stillNamed(long id, String username) {
        Known before = known.get(id);
        if (before != null && before.username().equals(username) && clock.instant().isBefore(before.until())) {
            return true;
        }
        Optional<String> stored;
        try {
            stored = read(id);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        } catch (ExecutionException | TimeoutException e) {
            log.warn("A signed-in user could not be looked up and is let through — userId={}: {}", id,
                e.getClass().getSimpleName());
            return true;
        }
        boolean same = stored.filter(name -> name.equals(username)).isPresent();
        if (same) {
            known.put(id, new Known(username, clock.instant().plus(BELIEVED)));
        } else {
            known.remove(id);
        }
        return same;
    }

    /** One read at a time for each id, so that a database that hangs holds one connection and not one a request. */
    private Optional<String> read(long id) throws InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<Optional<String>> read = reading.computeIfAbsent(id,
            key -> CompletableFuture.supplyAsync(() -> users.findById(key).map(User::getUsername), executor));
        // Also for one that nobody waited for to the end.
        read.whenComplete((name, failure) -> reading.remove(id, read));
        return read.get(databaseWait.toMillis(), TimeUnit.MILLISECONDS);
    }
}
