package com.tomato.live.rider;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** Rider-specific data. Shares its id with the users row. Capacity = max orders carried at once. */
@Entity
@Table(name = "rider_profiles")
public class RiderProfile implements Persistable<UUID> {

    @Id
    private UUID userId;

    private int capacity;

    // Lets Spring Data INSERT directly instead of doing SELECT-then-INSERT for an assigned id.
    @Transient
    private boolean isNew = true;

    protected RiderProfile() {
    }

    public RiderProfile(UUID userId, int capacity) {
        this.userId = userId;
        this.capacity = capacity;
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

    public int getCapacity() {
        return capacity;
    }
}
