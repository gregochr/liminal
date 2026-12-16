package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock private UserService userService;

    private UserController controller;

    @BeforeEach
    void setUp() {
        controller = new UserController(userService) {
            @Override
            Long resolveCurrentUserId() {
                return 1L;
            }
        };
    }

    @Test
    void me_returnsUserInfo() {
        User user = User.builder()
                .id(1L)
                .username("alice")
                .displayName("Alice")
                .role(Role.USER)
                .build();
        when(userService.getById(1L)).thenReturn(user);

        Map<String, Object> result = controller.me();

        assertThat(result).containsEntry("id", 1L);
        assertThat(result).containsEntry("username", "alice");
        assertThat(result).containsEntry("displayName", "Alice");
        assertThat(result).containsEntry("role", "USER");
    }
}
