package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private PlaybackConfigRepository configRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepository, configRepository, passwordEncoder);
    }

    // -- register --

    @Test
    void register_createsUserAndConfig() {
        when(userRepository.existsByUsername("alice")).thenReturn(false);
        when(passwordEncoder.encode("pass123")).thenReturn("hashed");
        when(userRepository.save(argThat((User u) -> "alice".equals(u.getUsername())))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(1L);
            return u;
        });

        User user = service.register("alice", "Alice", "pass123");

        assertThat(user.getUsername()).isEqualTo("alice");
        assertThat(user.getDisplayName()).isEqualTo("Alice");
        assertThat(user.getPasswordHash()).isEqualTo("hashed");
        assertThat(user.getRole()).isEqualTo(Role.USER);

        ArgumentCaptor<PlaybackConfig> captor = ArgumentCaptor.forClass(PlaybackConfig.class);
        verify(configRepository).save(captor.capture());
        PlaybackConfig config = captor.getValue();
        assertThat(config.getUser()).isSameAs(user);
        assertThat(config.isSonosEnabled()).isTrue();
    }

    @Test
    void register_throwsWhenUsernameTaken() {
        when(userRepository.existsByUsername("alice")).thenReturn(true);

        assertThatThrownBy(() -> service.register("alice", "Alice", "pass"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already taken");
    }

    @Test
    void register_saysAUsernameTakenByAnotherAtTheSameMomentIsTaken() {
        when(passwordEncoder.encode("pass123")).thenReturn("hashed");
        when(userRepository.save(argThat((User u) -> "alice".equals(u.getUsername()))))
                .thenThrow(new DataIntegrityViolationException("unique"));

        assertThatThrownBy(() -> service.register("alice", "Alice", "pass123"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Username already taken: alice");
        verifyNoInteractions(configRepository);
    }

    static Stream<Arguments> unusable() {
        String tooLong = "a".repeat(256);
        return Stream.of(
                arguments(null, "Alice", "pass", "username", "Choose a username."),
                arguments("", "Alice", "pass", "username", "Choose a username."),
                arguments(tooLong, "Alice", "pass", "username", "Use no more than 255 characters."),
                arguments("a\0b", "Alice", "pass", "username", "This holds a character that cannot be kept."),
                arguments("alice", null, "pass", "displayName", "Enter your name."),
                arguments("alice", " ", "pass", "displayName", "Enter your name."),
                arguments("alice", tooLong, "pass", "displayName", "Use no more than 255 characters."),
                arguments("alice", "Alice", null, "password", "Choose a password."),
                arguments("alice", "Alice", "  ", "password", "Choose a password."),
                arguments("alice", "Alice", "p".repeat(73), "password", "Choose a shorter password."),
                arguments("alice", "Alice", "é".repeat(37), "password", "Choose a shorter password."));
    }

    @ParameterizedTest
    @MethodSource("unusable")
    void register_refusesAFieldThatIsMissingOrCannotBeKept(String username, String displayName, String password,
            String field, String sentence) {
        assertThatThrownBy(() -> service.register(username, displayName, password))
                .isInstanceOfSatisfying(FieldsException.class,
                        refusal -> assertThat(refusal.fields()).containsExactly(entry(field, sentence)));
        verifyNoInteractions(userRepository, configRepository, passwordEncoder);
    }

    @Test
    void register_acceptsTheLongestNamesAndPasswordThatFit() {
        String name = "a".repeat(255);
        String password = "é".repeat(36);
        when(passwordEncoder.encode(password)).thenReturn("hashed");
        when(userRepository.save(argThat((User u) -> name.equals(u.getDisplayName()))))
                .thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.register(name, name, password).getUsername()).isEqualTo(name);
    }

    // -- authenticate --

    static Stream<Arguments> missingCredentials() {
        return Stream.of(arguments(null, "pass"), arguments("alice", null), arguments(null, null));
    }

    @ParameterizedTest
    @MethodSource("missingCredentials")
    void authenticate_answersSomethingMissingLikeAWrongPasswordWithoutLookingTheAccountUp(String username,
            String password) {
        assertThatThrownBy(() -> service.authenticate(username, password))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid username or password");
        verifyNoInteractions(userRepository, passwordEncoder);
    }

    @Test
    void authenticate_returnsUserOnSuccess() {
        User user = User.builder().id(1L).username("alice").passwordHash("hashed").build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("pass123", "hashed")).thenReturn(true);

        User result = service.authenticate("alice", "pass123");

        assertThat(result).isSameAs(user);
    }

    @Test
    void authenticate_throwsOnBadUsername() {
        when(userRepository.findByUsername("nobody")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.authenticate("nobody", "pass"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid username or password");
    }

    @Test
    void authenticate_throwsOnBadPassword() {
        User user = User.builder().id(1L).username("alice").passwordHash("hashed").build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> service.authenticate("alice", "wrong"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid username or password");
    }

    // -- getById --

    @Test
    void getById_returnsUser() {
        User user = User.builder().id(1L).username("alice").build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        assertThat(service.getById(1L)).isSameAs(user);
    }

    @Test
    void getById_throwsWhenNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("User not found");
    }

    @Test
    void register_refusesANameThatBeginsWithACharacterThatCannotBeKept() {
        assertThatThrownBy(() -> service.register("\0alice", "Alice", "pass"))
                .isInstanceOf(FieldsException.class);
    }
}
