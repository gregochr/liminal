package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.settings.CatalogueView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.json.JsonCompareMode;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class CatalogueControllerTest {

    @Mock private CatalogueService catalogues;

    @Test
    void answersWhatThereIsToChooseFrom() throws Exception {
        when(catalogues.view()).thenReturn(new CatalogueView(
            new CatalogueView.Sonos(true, List.of(new CatalogueView.Room("atrium", "Atrium", null, true)),
                List.of()),
            new CatalogueView.Hue(false, List.of(), List.of())));

        Mvc.of(new CatalogueController(catalogues)).perform(get("/api/catalogue"))
            .andExpect(status().isOk())
            .andExpect(content().json("{\"sonos\":{\"available\":true,\"rooms\":[{\"key\":\"atrium\","
                + "\"name\":\"Atrium\",\"volumeCap\":null,\"pinned\":true}],\"favourites\":[]},"
                + "\"hue\":{\"available\":false,\"rooms\":[],\"zones\":[]}}", JsonCompareMode.STRICT));
    }
}
