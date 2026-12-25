package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.settings.SettingsRequest;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's playback settings. */
@RestController
@RequestMapping("/api/config")
public class SettingsController {

    private final SettingsService settings;

    /** Creates the controller. */
    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    /** The settings. */
    @GetMapping
    public SettingsView get(@AuthenticationPrincipal Long userId) {
        return settings.get(userId);
    }

    /** Saves the whole of the settings. */
    @PutMapping
    public SettingsView save(@AuthenticationPrincipal Long userId, @RequestBody SettingsRequest request) {
        return settings.save(userId, request);
    }
}
