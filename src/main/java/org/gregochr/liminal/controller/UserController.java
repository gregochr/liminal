package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.UserService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Endpoints about the signed-in user. */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    /** Creates the controller with the user service. */
    public UserController(UserService userService) {
        this.userService = userService;
    }

    /** Returns the signed-in user's profile. */
    @GetMapping("/me")
    public Map<String, Object> me() {
        Long userId = resolveCurrentUserId();
        User user = userService.getById(userId);
        return Map.of(
                "id", user.getId(),
                "username", user.getUsername(),
                "displayName", user.getDisplayName(),
                "role", user.getRole().name()
        );
    }

    Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Long userId) {
            return userId;
        }
        throw new IllegalStateException("No authenticated user");
    }
}
