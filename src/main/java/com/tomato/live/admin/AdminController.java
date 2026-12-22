package com.tomato.live.admin;

import com.tomato.live.auth.Role;
import com.tomato.live.auth.UserRepository;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final UserRepository users;

    public AdminController(UserRepository users) {
        this.users = users;
    }

    public record UserSummary(String id, String email, String name, Role role) {
    }

    /** Latest 100 users. ADMIN only: proves role enforcement works end to end. */
    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public List<UserSummary> listUsers() {
        return users.findTop100ByOrderByCreatedAtDesc().stream()
                .map(u -> new UserSummary(u.getId().toString(), u.getEmail(), u.getName(), u.getRole()))
                .toList();
    }
}
