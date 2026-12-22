package com.tomato.live.restaurant;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RestaurantProfileRepository extends JpaRepository<RestaurantProfile, UUID> {
}
