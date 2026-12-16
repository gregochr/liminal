package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers users and checks their credentials. */
@Service
@Slf4j
public class UserService {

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

    /** Registers a new user with default playback settings, failing if the username is taken. */
    @Transactional
    public User register(String username, String displayName, String password) {
        if (userRepository.existsByUsername(username)) {
            throw new IllegalArgumentException("Username already taken: " + username);
        }

        User user = User.builder()
                .username(username)
                .displayName(displayName)
                .passwordHash(passwordEncoder.encode(password))
                .role(Role.USER)
                .build();

        User saved = userRepository.save(user);

        // Create default PlaybackConfig for new user
        PlaybackConfig config = PlaybackConfig.builder()
                .user(saved)
                .sonosEnabled(true)
                .spotifyEnabled(false)
                .spotifyConnected(false)
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sleepServiceType("CLASSIC_FM")
                .sleepStreamId("classicfm")
                .build();
        configRepository.save(config);

        log.info("Registered user: {} ({})", LogSafe.value(saved.getUsername()), saved.getId());
        return saved;
    }

    /** Checks a username and password and returns the user, or fails with the same message for either being wrong. */
    public User authenticate(String username, String password) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Invalid username or password"));

        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid username or password");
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
