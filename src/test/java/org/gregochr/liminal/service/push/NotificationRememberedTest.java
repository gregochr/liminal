package org.gregochr.liminal.service.push;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** What is remembered of the devices for when the database cannot be read. */
class NotificationRememberedTest extends NotificationFixture {

    @Test
    void theLastKnownDevicesAreToldWhileTheDatabaseCannotBeRead() {
        service.subscribe(sam, request(ENDPOINT, "key"));
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        assertThat(failing.deliver(sam, "one", "read")).isEqualTo(1);
        down.set(true);

        assertThat(failing.deliver(sam, "two", "remembered")).isEqualTo(1);
        assertThat(allLogged()).doesNotContain("secret-token");
    }

    @Test
    void devicesAreKnownFromStartUpThoughNeverReadSince() {
        service.subscribe(sam, request(ENDPOINT, "key"));
        KnownDevices[] known = new KnownDevices[1];
        NotificationService failing = failingReads(new AtomicBoolean(true), known);
        known[0].load();

        assertThat(failing.deliver(sam, "Alarm failed", "x")).isEqualTo(1);
    }

    @Test
    void aDeviceSignedOutGoneOrTakenByAnotherIsForgottenToo() {
        String gone = ENDPOINT + "-gone";
        String taken = ENDPOINT + "-taken";
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        failing.subscribe(sam, request(ENDPOINT, "key"));
        failing.subscribe(sam, request(gone, "key"));
        failing.subscribe(sam, request(taken, "key"));
        answers.put(gone, 410);
        assertThat(failing.deliver(sam, "one", "read")).isEqualTo(2);
        failing.unsubscribe(sam, ENDPOINT);
        failing.subscribe(alex, request(taken, "key"));
        down.set(true);
        payloads.clear();

        assertThat(failing.deliver(sam, "two", "remembered")).isZero();
        assertThat(payloads).isEmpty();
    }

    @Test
    void signingOutWithTheDatabaseDownForgetsThatDeviceOfThatUserAndNoOther() {
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        failing.subscribe(sam, request(ENDPOINT, "k"));
        failing.subscribe(sam, request(ENDPOINT + "-tablet", "k"));
        down.set(true);

        assertThatThrownBy(() -> failing.unsubscribe(alex, ENDPOINT))
            .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(told(failing)).isEqualTo(2);
        assertThatThrownBy(() -> failing.unsubscribe(sam, ENDPOINT))
            .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(told(failing)).isEqualTo(1);
    }

    @Test
    void aDeviceReadAgainAsItWasBeingSignedOutIsForgottenAllTheSame() {
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        AtomicBoolean down = new AtomicBoolean();
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByUserId(sam);
        }).when(repository).findByUserId(sam);
        KnownDevices known = new KnownDevices(repository);
        NotificationService racing = over(repository, known);
        racing.subscribe(sam, request(ENDPOINT, "k"));
        PushSubscription mine = subscriptions.findByUserId(sam).getFirst();
        doAnswer(call -> {
            // An alert reads the devices just before the row goes.
            known.of(sam);
            subscriptions.delete(call.getArgument(0, PushSubscription.class));
            return null;
        }).when(repository).delete(org.mockito.ArgumentMatchers.argThat(
            (PushSubscription device) -> device != null && device.getId().equals(mine.getId())));

        racing.unsubscribe(sam, ENDPOINT);
        down.set(true);

        assertThat(told(racing)).isZero();
    }

    @Test
    void aDeviceReadAgainAsItWasBeingDroppedAsGoneIsNotToldAgain() {
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        AtomicBoolean down = new AtomicBoolean();
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByUserId(sam);
        }).when(repository).findByUserId(sam);
        KnownDevices known = new KnownDevices(repository);
        NotificationService racing = over(repository, known);
        racing.subscribe(sam, request(ENDPOINT, "k"));
        PushSubscription mine = subscriptions.findByUserId(sam).getFirst();
        doAnswer(call -> {
            known.of(sam);
            subscriptions.delete(call.getArgument(0, PushSubscription.class));
            return null;
        }).when(repository).delete(org.mockito.ArgumentMatchers.argThat(
            (PushSubscription device) -> device != null && device.getId().equals(mine.getId())));
        answers.put(ENDPOINT, 410);

        assertThat(told(racing)).isZero();
        answers.put(ENDPOINT, 201);
        down.set(true);

        assertThat(told(racing)).isZero();
    }

    @Test
    void aLoadAlreadyRunningDoesNotBringASignedOutDeviceBack() throws Exception {
        service.subscribe(sam, request(ENDPOINT, "k"));
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch signedOut = new CountDownLatch(1);
        doAnswer(call -> {
            List<PushSubscription> before = subscriptions.findAll();
            read.countDown();
            assertThat(signedOut.await(5, TimeUnit.SECONDS)).isTrue();
            return before;
        }).when(repository).findAll();
        doThrow(new DataAccessResourceFailureException("down")).when(repository).findByUserId(sam);
        KnownDevices known = new KnownDevices(repository);
        CompletableFuture<Void> loading = CompletableFuture.runAsync(known::load,
            task -> Thread.ofPlatform().daemon().start(task));
        assertThat(read.await(5, TimeUnit.SECONDS)).isTrue();

        over(repository, known).unsubscribe(sam, ENDPOINT);
        signedOut.countDown();
        loading.get(5, TimeUnit.SECONDS);

        assertThat(known.of(sam)).isEmpty();
    }

    @Test
    void whatIsReadAfterAChangeIsStillKept() {
        AtomicBoolean down = new AtomicBoolean();
        KnownDevices[] known = new KnownDevices[1];
        NotificationService failing = failingReads(down, known);
        failing.subscribe(sam, request(ENDPOINT, "k"));
        // One added elsewhere, seen by the next read.
        service.subscribe(sam, request(ENDPOINT + "-phone", "k"));
        assertThat(told(failing)).isEqualTo(2);
        down.set(true);

        assertThat(told(failing)).isEqualTo(2);
    }

    @Test
    void aStartUpWithoutTheDatabaseIsNotStoppedAndDevicesAreReadWhenFirstNeeded() {
        service.subscribe(sam, request(ENDPOINT, "k"));
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        doThrow(new DataAccessResourceFailureException("down")).when(repository).findAll();
        doAnswer(call -> subscriptions.findByUserId(sam)).when(repository).findByUserId(sam);
        KnownDevices known = new KnownDevices(repository);

        known.load();

        assertThat(told(over(repository, known))).isEqualTo(1);
    }

    @Test
    void aListReadAsADeviceWasForgottenIsNotKept() {
        service.subscribe(sam, request(ENDPOINT, "k"));
        List<PushSubscription> before = subscriptions.findByUserId(sam);
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class);
        KnownDevices known = new KnownDevices(repository);
        AtomicBoolean down = new AtomicBoolean();
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            known.forget(ENDPOINT);
            return before;
        }).when(repository).findByUserId(sam);
        known.of(sam);
        down.set(true);

        assertThat(known.of(sam)).isEmpty();
    }

    @Test
    void anotherUserSigningOutAnAddressThatIsNotTheirsForgetsNothing() {
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        failing.subscribe(sam, request(ENDPOINT, "k"));
        failing.subscribe(alex, request(ENDPOINT + "-alex", "k"));
        down.set(true);

        assertThatThrownBy(() -> failing.unsubscribe(alex, ENDPOINT))
            .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(told(failing)).isEqualTo(1);
    }

    @Test
    void aGoneDeviceThatCannotBeDeletedIsForgottenAllTheSame() {
        PushSubscriptionRepository repository = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        AtomicBoolean down = new AtomicBoolean();
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByUserId(sam);
        }).when(repository).findByUserId(sam);
        KnownDevices known = new KnownDevices(repository);
        NotificationService failing = over(repository, known);
        failing.subscribe(sam, request(ENDPOINT, "k"));
        PushSubscription mine = subscriptions.findByUserId(sam).getFirst();
        doThrow(new DataAccessResourceFailureException("down")).when(repository).delete(argThat(
            (PushSubscription device) -> device != null && device.getId().equals(mine.getId())));
        answers.put(ENDPOINT, 410);
        told.clear();

        assertThat(told(failing)).isZero();
        assertThat(told).isEmpty();
        assertThat(allLogged()).contains("could not be deleted").doesNotContain("secret-token");
        down.set(true);
        payloads.clear();

        assertThat(told(failing)).isZero();
        assertThat(payloads).isEmpty();
    }
}
