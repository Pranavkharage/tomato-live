package com.tomato.live.auth;

import com.tomato.live.auth.AuthDtos.AuthResponse;
import com.tomato.live.auth.AuthDtos.LoginRequest;
import com.tomato.live.auth.AuthDtos.RegisterRequest;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.RateLimiters;
import com.tomato.live.restaurant.RestaurantProfile;
import com.tomato.live.restaurant.RestaurantProfileRepository;
import com.tomato.live.rider.RiderProfile;
import com.tomato.live.rider.RiderProfileRepository;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final int DEFAULT_RIDER_CAPACITY = 2;

    private final UserRepository users;
    private final RiderProfileRepository riders;
    private final RestaurantProfileRepository restaurants;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RateLimiters limiters;

    public AuthService(UserRepository users, RiderProfileRepository riders,
                       RestaurantProfileRepository restaurants, PasswordEncoder encoder, JwtService jwt,
                       RateLimiters limiters) {
        this.users = users;
        this.riders = riders;
        this.restaurants = restaurants;
        this.encoder = encoder;
        this.jwt = jwt;
        this.limiters = limiters;
    }

    @Transactional
    public AuthResponse register(RegisterRequest r) {
        if (r.role() == Role.ADMIN) {
            throw ApiException.badRequest("ROLE_NOT_ALLOWED", "ADMIN accounts cannot be self-registered");
        }
        if (r.role() == Role.RESTAURANT && (r.lat() == null || r.lng() == null)) {
            throw ApiException.badRequest("VALIDATION_FAILED", "lat and lng are required for RESTAURANT accounts");
        }
        String email = r.email().trim().toLowerCase(Locale.ROOT);
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }

        User user = users.save(new User(email, encoder.encode(r.password()), r.name().trim(), r.role()));

        if (r.role() == Role.RIDER) {
            int capacity = r.riderCapacity() == null ? DEFAULT_RIDER_CAPACITY : r.riderCapacity();
            riders.save(new RiderProfile(user.getId(), capacity));
        } else if (r.role() == Role.RESTAURANT) {
            restaurants.save(new RestaurantProfile(user.getId(), user.getName(), r.lat(), r.lng()));
        }
        return toResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest r) {
        String email = r.email().trim().toLowerCase(Locale.ROOT);
        if (limiters.loginFailures.isBlocked(email)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                    "Too many failed logins for this account. Try again in a few minutes.");
        }
        User user = users.findByEmail(email)
                .filter(u -> encoder.matches(r.password(), u.getPasswordHash()))
                .orElse(null);
        if (user == null) {
            limiters.loginFailures.record(email);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        limiters.loginFailures.reset(email);
        return toResponse(user);
    }

    private AuthResponse toResponse(User user) {
        return new AuthResponse(jwt.issue(user.getId(), user.getRole()),
                user.getId().toString(), user.getRole(), user.getName());
    }
}
