package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.properties.VapidProperties;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock private PushSubscriptionRepository subscriptionRepository;
    @Mock private UserRepository userRepository;

    private NotificationService service;

    @BeforeEach
    void setUp() {
        VapidProperties vapidProperties = new VapidProperties();
        // No VAPID keys — push service won't initialize (fine for unit tests)
        service = new NotificationService(subscriptionRepository, userRepository, vapidProperties, new ObjectMapper());
        service.init();
    }

    // -- subscribe --

    @Test
    void subscribe_createsNewSubscription() {
        User user = User.builder().id(1L).username("alice").build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(subscriptionRepository.existsByUserIdAndEndpoint(1L, "https://push.example.com/1")).thenReturn(false);
        when(subscriptionRepository.save(any())).thenAnswer(inv -> {
            PushSubscription s = inv.getArgument(0);
            s.setId(101L);
            return s;
        });

        PushSubscription result = service.subscribe(1L, "https://push.example.com/1", "p256dh-key", "auth-key");

        assertThat(result.getEndpoint()).isEqualTo("https://push.example.com/1");
        assertThat(result.getP256dh()).isEqualTo("p256dh-key");
        assertThat(result.getAuth()).isEqualTo("auth-key");
        assertThat(result.getUser()).isSameAs(user);
    }

    @Test
    void subscribe_returnsExistingIfDuplicate() {
        User user = User.builder().id(1L).username("alice").build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(subscriptionRepository.existsByUserIdAndEndpoint(1L, "https://push.example.com/1")).thenReturn(true);

        PushSubscription existing = PushSubscription.builder()
                .id(102L).user(user).endpoint("https://push.example.com/1").p256dh("key").auth("auth").build();
        when(subscriptionRepository.findByUserId(1L)).thenReturn(List.of(existing));

        PushSubscription result = service.subscribe(1L, "https://push.example.com/1", "p256dh-key", "auth-key");

        assertThat(result.getId()).isEqualTo(102L);
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    void subscribe_throwsWhenUserNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.subscribe(99L, "endpoint", "key", "auth"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("User not found");
    }

    // -- sendToUser --

    @Test
    void sendToUser_skipsWhenPushServiceNotInitialized() {
        // pushService is null (no VAPID keys)
        service.sendToUser(1L, "Title", "Body");

        verifyNoInteractions(subscriptionRepository);
    }

    // -- convenience methods --

    @Test
    void notifyAlarmFailure_formatsTitleAndBody() {
        NotificationService spy = spy(service);
        doNothing().when(spy).sendToUser(any(), any(), any());

        spy.notifyAlarmFailure(1L, 5L, "Device unreachable");

        verify(spy).sendToUser(eq(1L), eq("Alarm Failed"), eq("Alarm 5 failed to start: Device unreachable"));
    }

    @Test
    void notifyPlaybackStopped_formatsTitleAndBody() {
        NotificationService spy = spy(service);
        doNothing().when(spy).sendToUser(any(), any(), any());

        spy.notifyPlaybackStopped(1L, 5L);

        verify(spy).sendToUser(eq(1L), eq("Playback Stopped"), eq("Playback stopped unexpectedly during alarm 5"));
    }

    @Test
    void notifyTokenRefreshFailed_formatsTitleAndBody() {
        NotificationService spy = spy(service);
        doNothing().when(spy).sendToUser(any(), any(), any());

        spy.notifyTokenRefreshFailed(1L, "Spotify");

        verify(spy).sendToUser(
                eq(1L), eq("Token Refresh Failed"), eq("Spotify token refresh failed — reconnect in Settings"));
    }
}
