package org.gregochr.liminal.service;

import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SignedInUsersTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final MutableClock clock = new MutableClock();
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Thread> readers = new CopyOnWriteArrayList<>();
    private final SignedInUsers users = new SignedInUsers(repository, Runnable::run, clock,
        Duration.ofSeconds(1));

    @AfterEach
    void letGo() {
        release.countDown();
    }

    private static Optional<User> named(String name) {
        return Optional.of(User.builder().username(name).build());
    }

    private SignedInUsers onThreads(Duration patience) {
        return new SignedInUsers(repository, task -> {
            Thread reader = Thread.ofPlatform().daemon().unstarted(task);
            readers.add(reader);
            reader.start();
        }, clock, patience);
    }

    private void hangs() {
        when(repository.findById(1L)).thenAnswer(call -> {
            release.await();
            return Optional.empty();
        });
    }

    @Test
    void onlyTheStoredUserOfThatIdAndNameIsStillNamed() {
        when(repository.findById(1L)).thenReturn(named("sam"));
        when(repository.findById(2L)).thenReturn(Optional.empty());

        assertThat(users.stillNamed(1, "sam")).isTrue();
        assertThat(users.stillNamed(1, "alex")).isFalse();
        assertThat(users.stillNamed(2, "sam")).isFalse();
    }

    @Test
    void aNoIsNotRememberedAsAYes() {
        when(repository.findById(1L)).thenReturn(named("sam"));

        assertThat(users.stillNamed(1, "alex")).isFalse();
        assertThat(users.stillNamed(1, "alex")).isFalse();
    }

    @Test
    void aYesIsBelievedForAWhileForThatNameOnly() {
        when(repository.findById(1L)).thenReturn(named("sam"));
        users.stillNamed(1, "sam");
        clock.advance(SignedInUsers.BELIEVED.minusSeconds(1));
        assertThat(users.stillNamed(1, "sam")).isTrue();
        verify(repository, times(1)).findById(1L);

        assertThat(users.stillNamed(1, "alex")).isFalse();
        verify(repository, times(2)).findById(1L);
        users.stillNamed(1, "sam");
        clock.advance(SignedInUsers.BELIEVED);
        users.stillNamed(1, "sam");

        verify(repository, times(4)).findById(1L);
    }

    @Test
    void aDatabaseThatFailsLetsTheSignedTokenThroughAndIsAskedAgainNextTime() {
        when(repository.findById(1L)).thenThrow(new DataAccessResourceFailureException("down"))
            .thenReturn(named("alex"));

        assertThat(users.stillNamed(1, "sam")).isTrue();
        assertThat(users.stillNamed(1, "sam")).isFalse();
    }

    @Test
    void aDatabaseThatHangsIsNotWaitedForAndHasOneReadOutForEachUser() {
        hangs();
        SignedInUsers waiting = onThreads(Duration.ofMillis(50));

        assertThat(waiting.stillNamed(1, "sam")).isTrue();
        assertThat(waiting.stillNamed(1, "sam")).isTrue();

        assertThat(readers).hasSize(1);
    }

    @Test
    void aReadThatAnswersLateIsNotTheNextRequestsAnswer() throws InterruptedException {
        hangs();
        SignedInUsers waiting = onThreads(Duration.ofMillis(50));
        waiting.stillNamed(1, "sam");

        release.countDown();
        assertThat(readers.getFirst().join(Duration.ofSeconds(5))).isTrue();
        waiting.stillNamed(1, "sam");

        assertThat(readers).hasSize(2);
    }

    @Test
    void anInterruptedRequestGoesThroughAndStaysInterrupted() {
        hangs();
        SignedInUsers waiting = onThreads(Duration.ofSeconds(5));
        Thread.currentThread().interrupt();

        assertThat(waiting.stillNamed(1, "sam")).isTrue();

        assertThat(Thread.interrupted()).isTrue();
    }
}
