package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.settings.CatalogueView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What there is to choose from. */
@RestController
@RequestMapping("/api/catalogue")
public class CatalogueController {

    private final CatalogueService catalogues;

    /** Creates the controller. */
    public CatalogueController(CatalogueService catalogues) {
        this.catalogues = catalogues;
    }

    /** The rooms, favourites and lights on offer. */
    @GetMapping
    public CatalogueView catalogue() {
        return catalogues.view();
    }
}
