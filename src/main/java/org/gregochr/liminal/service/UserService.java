package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Registers users and checks their credentials. */
@Service
@Slf4j
public class UserService {

    /** What the database keeps of a username or a display name. */
    private static final int LONGEST_NAME = 255;

    /** bcrypt takes no more than this. */
    private static final int LONGEST_PASSWORD_BYTES = 72;

    private static final String BAD_CREDENTIALS = "Invalid username or password";

    private final UserRepository userRepository;
    private final PlaybackConfigRepository configRepository;
    private final PasswordEncoder passwordEncoder;

    /** Creates the service with the user store, the settings store and the password encoder. */
    public UserService(UserRepository userRepository,
                       PlaybackConfigRepository configRepository,
                       PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.configRepository = configRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Registers a new user with default playback settings, failing if the username is taken.
     *
     * @throws FieldsException if a field is missing or cannot be kept
     */
    @Transactional
    public User register(String username, String displayName, String password) {
        check(username, displayName, password);
        if (userRepository.existsByUsername(username)) {
            throw taken(username);
        }

        User user = User.builder()
                .username(username)
                .displayName(displayName)
                .passwordHash(passwordEncoder.encode(password))
                .role(Role.USER)
                .build();

        User saved;
        try {
            saved = userRepository.save(user);
        } catch (DataIntegrityViolationException e) {
            // Somebody else took the name between the check and the insert: the only rule left to break.
            throw taken(username);
        }

        // Create default PlaybackConfig for new user
        PlaybackConfig config = PlaybackConfig.builder().user(saved).build();
        configRepository.save(config);

        log.info("Registered user: {} ({})", LogSafe.value(saved.getUsername()), saved.getId());
        return saved;
    }

    private static IllegalArgumentException taken(String username) {
        return new IllegalArgumentException("Username already taken: " + username);
    }

    private static void check(String username, String displayName, String password) {
        Map<String, String> fields = new LinkedHashMap<>();
        checkName(fields, "username", username, "Choose a username.");
        checkName(fields, "displayName", displayName, "Enter your name.");
        if (password == null || password.isBlank()) {
            fields.put("password", "Choose a password.");
        } else if (password.getBytes(StandardCharsets.UTF_8).length > LONGEST_PASSWORD_BYTES) {
            fields.put("password", "Choose a shorter password.");
        }
        if (!fields.isEmpty()) {
            throw new FieldsException(fields);
        }
    }

    private static void checkName(Map<String, String> fields, String field, String value, String missing) {
        if (value == null || value.isBlank()) {
            fields.put(field, missing);
        } else if (value.length() > LONGEST_NAME) {
            fields.put(field, "Use no more than " + LONGEST_NAME + " characters.");
        } else if (value.indexOf('\0') >= 0) {
            fields.put(field, "This holds a character that cannot be kept.");
        }
    }

    /** Checks a username and password and returns the user, or fails with the same message for either being wrong. */
    public User authenticate(String username, String password) {
        // Refused before the account is looked for, so that the answer does not tell whether there is one.
        if (username == null || password == null) {
            throw new IllegalArgumentException(BAD_CREDENTIALS);
        }
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException(BAD_CREDENTIALS));

        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException(BAD_CREDENTIALS);
        }

        return user;
    }

    /** Finds a user by id, failing if there is none. */
    @Transactional(readOnly = true)
    public User getById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + id));
    }
}
