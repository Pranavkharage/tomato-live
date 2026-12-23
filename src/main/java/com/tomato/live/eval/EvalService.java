package com.tomato.live.eval;

import com.tomato.live.auth.JwtService;
import com.tomato.live.auth.Role;
import com.tomato.live.auth.User;
import com.tomato.live.auth.UserRepository;
import com.tomato.live.eval.EvalDtos.CustomerActor;
import com.tomato.live.eval.EvalDtos.EvalActorsRequest;
import com.tomato.live.eval.EvalDtos.EvalActorsResponse;
import com.tomato.live.eval.EvalDtos.Near;
import com.tomato.live.eval.EvalDtos.RestaurantActor;
import com.tomato.live.eval.EvalDtos.RiderActor;
import com.tomato.live.restaurant.RestaurantProfile;
import com.tomato.live.restaurant.RestaurantProfileRepository;
import com.tomato.live.rider.RiderProfile;
import com.tomato.live.rider.RiderProfileRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates throw-away riders/restaurants/customers with ready-to-use JWTs for the automated tests.
 * Only exists when EVAL_ENABLED=true.
 */
@Service
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalService {

    private static final Duration TOKEN_TTL = Duration.ofDays(7);
    private static final int DEFAULT_RIDER_CAPACITY = 2;
    private static final double DEFAULT_LAT = 18.5204;   // Pune, used only if "near" is omitted
    private static final double DEFAULT_LNG = 73.8567;
    private static final double SPREAD_DEGREES = 0.04;   // roughly +/- 2 km

    private final UserRepository users;
    private final RiderProfileRepository riderProfiles;
    private final RestaurantProfileRepository restaurantProfiles;
    private final JwtService jwt;
    /** Eval actors never log in with a password; one shared random hash avoids 400+ slow BCrypt calls. */
    private final String unusablePasswordHash;

    public EvalService(UserRepository users, RiderProfileRepository riderProfiles,
                       RestaurantProfileRepository restaurantProfiles, JwtService jwt, PasswordEncoder encoder) {
        this.users = users;
        this.riderProfiles = riderProfiles;
        this.restaurantProfiles = restaurantProfiles;
        this.jwt = jwt;
        this.unusablePasswordHash = encoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest req) {
        int riderCount = orZero(req.riders());
        int restaurantCount = orZero(req.restaurants());
        int customerCount = orZero(req.customers());
        int capacity = req.riderCapacity() == null ? DEFAULT_RIDER_CAPACITY : req.riderCapacity();
        Near near = req.near() != null ? req.near() : new Near(DEFAULT_LAT, DEFAULT_LNG);

        List<User> riderUsers = newUsers("rider", Role.RIDER, riderCount);
        List<User> restaurantUsers = newUsers("restaurant", Role.RESTAURANT, restaurantCount);
        List<User> customerUsers = newUsers("customer", Role.CUSTOMER, customerCount);

        List<User> all = new ArrayList<>(riderCount + restaurantCount + customerCount);
        all.addAll(riderUsers);
        all.addAll(restaurantUsers);
        all.addAll(customerUsers);
        users.saveAll(all); // ids are generated on persist

        riderProfiles.saveAll(riderUsers.stream()
                .map(u -> new RiderProfile(u.getId(), capacity)).toList());

        List<RestaurantProfile> restaurantProfileList = restaurantUsers.stream()
                .map(u -> new RestaurantProfile(u.getId(), u.getName(), jitter(near.lat()), jitter(near.lng())))
                .toList();
        restaurantProfiles.saveAll(restaurantProfileList);

        List<RestaurantActor> restaurantActors = new ArrayList<>(restaurantCount);
        for (int i = 0; i < restaurantUsers.size(); i++) {
            User u = restaurantUsers.get(i);
            RestaurantProfile p = restaurantProfileList.get(i);
            restaurantActors.add(new RestaurantActor(u.getId().toString(), token(u), p.getLat(), p.getLng()));
        }

        return new EvalActorsResponse(
                riderUsers.stream().map(u -> new RiderActor(u.getId().toString(), token(u), capacity)).toList(),
                restaurantActors,
                customerUsers.stream().map(u -> new CustomerActor(u.getId().toString(), token(u))).toList());
    }

    private List<User> newUsers(String label, Role role, int count) {
        List<User> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new User("eval-" + label + "-" + UUID.randomUUID() + "@eval.local",
                    unusablePasswordHash, "Eval " + label + " " + (i + 1), role));
        }
        return list;
    }

    private String token(User u) {
        return jwt.issue(u.getId(), u.getRole(), TOKEN_TTL);
    }

    private static double jitter(double base) {
        return base + (ThreadLocalRandom.current().nextDouble() - 0.5) * SPREAD_DEGREES;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
