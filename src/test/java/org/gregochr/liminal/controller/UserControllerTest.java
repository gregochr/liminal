package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.json.JsonCompareMode;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock private UserService userService;

    @BeforeEach
    void signIn() {
        Mvc.signIn();
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    @Test
    void theSignedInUsersProfileIsAnsweredWithoutItsPasswordHash() throws Exception {
        when(userService.getById(Mvc.USER)).thenReturn(User.builder().id(Mvc.USER).username("alice")
            .displayName("Alice").passwordHash("secret-hash").role(Role.ADMIN).build());

        Mvc.of(new UserController(userService)).perform(get("/api/users/me"))
            .andExpect(status().isOk())
            .andExpect(content().json("{\"id\":7,\"username\":\"alice\",\"displayName\":\"Alice\","
                + "\"role\":\"ADMIN\"}", JsonCompareMode.STRICT));
    }
}
