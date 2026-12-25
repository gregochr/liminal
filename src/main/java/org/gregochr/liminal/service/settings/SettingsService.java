package org.gregochr.liminal.service.settings;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Choice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.UserNews;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads and saves a user's settings. Only what differs from what is saved is checked against a service's catalogue,
 * so that the rest can be changed while that service is down. No service is called in a transaction.
 */
@Service
@Slf4j
public class SettingsService {

    private final PlaybackConfigRepository configs;
    private final UserRepository users;
    private final CatalogueService catalogues;
    private final TransactionTemplate transactions;
    private final UserNews news;

    /** Makes it. */
    public SettingsService(PlaybackConfigRepository configs, UserRepository users, CatalogueService catalogues,
            UserNews news, PlatformTransactionManager manager) {
        this.configs = configs;
        this.users = users;
        this.catalogues = catalogues;
        this.news = news;
        this.transactions = new TransactionTemplate(manager);
    }

    /** The user's settings; the defaults if none are saved. */
    public SettingsView get(long userId) {
        return SettingsView.of(saved(userId));
    }

    private PlaybackConfig saved(long userId) {
        return configs.findByUserId(userId).orElseGet(() -> PlaybackConfig.builder().build());
    }

    /**
     * Saves the whole of a user's settings.
     *
     * @param userId the user
     * @param request what to save
     * @return what is now saved
     */
    public SettingsView save(long userId, SettingsRequest request) {
        SettingsShape.check(request);
        PlaybackConfig before = saved(userId);
        Map<String, String> fields = new LinkedHashMap<>();
        SonosPart sonos = sonos(request, before, fields);
        List<Choice> groups = groups(request, before, fields);
        if (!fields.isEmpty()) {
            throw new FieldsException(fields);
        }
        PlaybackConfig after = transactions.execute(status -> write(userId, request, sonos, groups));
        news.changed(userId);
        log.info("Settings saved — userId={}", userId);
        return SettingsView.of(after);
    }

    private record SonosPart(List<Choice> rooms, Choice wake, Choice sleep) {
    }

    private SonosPart sonos(SettingsRequest request, PlaybackConfig before, Map<String, String> fields) {
        List<String> chosen = request.sonosRooms().stream().map(SettingsRequest.Ref::key).toList();
        Map<String, String> names = names(before.getSonosRooms());
        Set<String> added = added(chosen, names);
        String wake = key(request.wakeFavourite());
        String sleep = key(request.sleepFavourite());
        boolean check = !added.isEmpty() || differs(wake, before.getWakeFavourite())
            || differs(sleep, before.getSleepFavourite());
        if (!check) {
            return new SonosPart(chosen.stream().map(room -> new Choice(room, names.get(room))).toList(),
                wake == null ? null : before.getWakeFavourite(), sleep == null ? null : before.getSleepFavourite());
        }
        SonosChoices choices = new SonosChoices(catalogues.readSonos().orElseThrow(() -> new UnavailableException(
            "liminal cannot reach Sonos to check your choice, so nothing was saved.")), fields);
        return new SonosPart(choices.rooms(chosen, added, names),
            choices.favourite("wakeFavourite", wake, before.getWakeFavourite()),
            choices.favourite("sleepFavourite", sleep, before.getSleepFavourite()));
    }

    private List<Choice> groups(SettingsRequest request, PlaybackConfig before, Map<String, String> fields) {
        List<String> chosen = request.hueGroups().stream().map(SettingsRequest.GroupRef::resource).toList();
        Map<String, String> names = names(before.getHueGroups());
        Set<String> added = added(chosen, names);
        if (added.isEmpty()) {
            return chosen.stream().map(resource -> new Choice(resource, names.get(resource))).toList();
        }
        HueChoices choices = new HueChoices(catalogues.readHue().orElseThrow(() -> new UnavailableException(
            "liminal cannot reach the Hue lights to check your choice, so nothing was saved.")));
        try {
            return choices.choose(chosen, added, names);
        } catch (FieldsException e) {
            fields.putAll(e.fields());
            return List.of();
        }
    }

    private static Set<String> added(List<String> chosen, Map<String, String> savedNames) {
        return chosen.stream().filter(key -> !savedNames.containsKey(key)).collect(Collectors.toSet());
    }

    private static Map<String, String> names(List<Choice> choices) {
        Map<String, String> names = new LinkedHashMap<>();
        choices.forEach(choice -> names.put(choice.key(), choice.name()));
        return names;
    }

    private static String key(SettingsRequest.Ref ref) {
        return ref == null ? null : ref.key();
    }

    private static boolean differs(String key, Choice saved) {
        return key != null && !Objects.equals(key, saved == null ? null : saved.key());
    }

    private PlaybackConfig write(long userId, SettingsRequest request, SonosPart sonos, List<Choice> groups) {
        PlaybackConfig config = configs.findByUserId(userId).orElseGet(
            () -> PlaybackConfig.builder().user(users.getReferenceById(userId)).build());
        config.setSonosEnabled(request.sonosEnabled());
        config.getSonosRooms().clear();
        config.getSonosRooms().addAll(sonos.rooms());
        config.setWakeFavourite(sonos.wake());
        config.setSleepFavourite(sonos.sleep());
        config.setSleepMinutes(request.sleepMinutes());
        config.setSleepCurve(request.sleepCurve());
        config.setHueEnabled(request.hueEnabled());
        config.getHueGroups().clear();
        config.getHueGroups().addAll(groups);
        return configs.save(config);
    }
}
