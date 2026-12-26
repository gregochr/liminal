package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.settings.SettingsRequest;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SettingsControllerTest {

    private static final SettingsView VIEW = new SettingsView(true,
        List.of(new SettingsView.Room("atrium", "Atrium")), new SettingsView.Favourite("birdsong", "Birdsong"),
        null, 20, "linear", false, List.of(new SettingsView.Group("rooms/den", "Den")));

    private static final String WIRE = "{\"sonosEnabled\":true,\"sonosRooms\":[{\"key\":\"atrium\","
        + "\"name\":\"Atrium\"}],\"wakeFavourite\":{\"key\":\"birdsong\",\"name\":\"Birdsong\"},"
        + "\"sleepFavourite\":null,\"sleepMinutes\":20,\"sleepCurve\":\"linear\",\"hueEnabled\":false,"
        + "\"hueGroups\":[{\"resource\":\"rooms/den\",\"name\":\"Den\"}]}";

    @Mock private SettingsService settings;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mvc.signIn();
        mvc = Mvc.of(new SettingsController(settings));
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    @Test
    void readsTheSignedInUsersSettings() throws Exception {
        when(settings.get(Mvc.USER)).thenReturn(VIEW);

        mvc.perform(get("/api/config")).andExpect(status().isOk()).andExpect(content().json(WIRE,
            JsonCompareMode.STRICT));
    }

    @Test
    void savesEveryFieldSentForTheSignedInUser() throws Exception {
        SettingsRequest request = new SettingsRequest(true, List.of(new SettingsRequest.Ref("atrium")),
            new SettingsRequest.Ref("birdsong"), null, 20, "linear", false,
            List.of(new SettingsRequest.GroupRef("rooms/den")));
        when(settings.save(Mvc.USER, request)).thenReturn(VIEW);

        mvc.perform(put("/api/config").contentType(MediaType.APPLICATION_JSON).content(WIRE))
            .andExpect(status().isOk()).andExpect(content().json(WIRE, JsonCompareMode.STRICT));
    }
}
