package com.tomato.live.rider;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RiderProfileRepository extends JpaRepository<RiderProfile, UUID> {
}
