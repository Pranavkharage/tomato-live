package com.tomato.live.restaurant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "restaurant_profiles")
public class RestaurantProfile implements Persistable<UUID> {

    @Id
    private UUID userId;

    private String name;

    private double lat;

    private double lng;

    @Transient
    private boolean isNew = true;

    protected RestaurantProfile() {
    }

    public RestaurantProfile(UUID userId, String name, double lat, double lng) {
        this.userId = userId;
        this.name = name;
        this.lat = lat;
        this.lng = lng;
    }

    @Override
    public UUID getId() {
        return userId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public String getName() {
        return name;
    }

    public double getLat() {
        return lat;
    }

    public double getLng() {
        return lng;
    }
}
