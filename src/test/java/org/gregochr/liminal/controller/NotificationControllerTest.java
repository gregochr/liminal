package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.push.SubscriptionRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class NotificationControllerTest {

    private static final String ENDPOINT = "https://push.example.test/abc";
    private static final String SUBSCRIBE = "/api/notifications/subscribe";

    @Mock private NotificationService notifications;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mvc.signIn();
        mvc = Mvc.of(new NotificationController(notifications));
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    @Test
    void answersThePublicKeyAndNullWhenAlertsAreNotSetUp() throws Exception {
        when(notifications.publicKey()).thenReturn("public-key", (String) null);

        mvc.perform(get("/api/notifications/key")).andExpect(status().isOk())
            .andExpect(content().json("{\"key\":\"public-key\"}", JsonCompareMode.STRICT));
        mvc.perform(get("/api/notifications/key"))
            .andExpect(content().json("{\"key\":null}", JsonCompareMode.STRICT));
    }

    @Test
    void keepsTheSubscriptionForTheSignedInUser() throws Exception {
        mvc.perform(post(SUBSCRIBE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endpoint\":\"" + ENDPOINT + "\",\"keys\":{\"p256dh\":\"p\",\"auth\":\"a\"}}"))
            .andExpect(status().isCreated());

        verify(notifications).subscribe(Mvc.USER,
            new SubscriptionRequest(ENDPOINT, new SubscriptionRequest.Keys("p", "a")));
    }

    @Test
    void forgetsTheSubscription() throws Exception {
        mvc.perform(delete(SUBSCRIBE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endpoint\":\"" + ENDPOINT + "\"}"))
            .andExpect(status().isNoContent());

        verify(notifications).unsubscribe(Mvc.USER, ENDPOINT);
    }

    @Test
    void forgettingWithoutSayingWhichIsRefused() throws Exception {
        mvc.perform(delete(SUBSCRIBE).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"Please check what you entered.\","
                + "\"fields\":{\"endpoint\":\"This is missing.\"}}", JsonCompareMode.STRICT));
        verifyNoInteractions(notifications);
    }

    @Test
    void sendsATestAlertAndSaysHowManyDevicesTookIt() throws Exception {
        when(notifications.deliver(Mvc.USER, "Test alert", "This is what an alarm that failed would look like."))
            .thenReturn(2);

        mvc.perform(post("/api/notifications/test")).andExpect(status().isOk())
            .andExpect(content().json("{\"devices\":2}", JsonCompareMode.STRICT));
    }
}
