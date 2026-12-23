package com.tomato.live.rider;

import com.tomato.live.auth.AuthUser;
import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.rider.RiderDtos.LocationRequest;
import com.tomato.live.rider.RiderDtos.LocationView;
import com.tomato.live.rider.RiderDtos.OfferActionResponse;
import com.tomato.live.rider.RiderDtos.OffersResponse;
import com.tomato.live.tracking.TrackingService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Everything a rider does. A rider can only act for their own id. */
@RestController
@RequestMapping("/api/riders")
@PreAuthorize("hasRole('RIDER')")
public class RiderController {

    private final RiderLocationStore locations;
    private final DispatchService dispatch;
    private final TrackingService tracking;

    public RiderController(RiderLocationStore locations, DispatchService dispatch, TrackingService tracking) {
        this.locations = locations;
        this.dispatch = dispatch;
        this.tracking = tracking;
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Send a location ping (every ~5 seconds)",
            description = "Kept in memory only (no database write). A rider silent for 60 seconds is offline and gets no offers.")
    public Map<String, Object> ping(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                    @Valid @RequestBody LocationRequest request) {
        requireSelf(caller, id);
        locations.update(id, request.lat(), request.lng());
        tracking.onRiderLocation(id); // returns at once when nobody is watching
        return Map.of("received", true);
    }

    @GetMapping("/{id}/location")
    @Operation(summary = "My last known location and whether I count as online")
    public LocationView lastLocation(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        requireSelf(caller, id);
        RiderLocationStore.Location l = locations.get(id)
                .orElseThrow(() -> ApiException.notFound("NO_LOCATION", "No location received yet"));
        return new LocationView(l.lat(), l.lng(), Instant.ofEpochMilli(l.updatedAtMillis()), locations.isOnline(l));
    }

    @GetMapping("/{id}/offers")
    @Operation(summary = "Live offers for me (each valid for 30 seconds)")
    public OffersResponse offers(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        requireSelf(caller, id);
        return new OffersResponse(dispatch.listOffers(id));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @Operation(summary = "Accept an offer",
            description = "200 if you got the order. 409 OFFER_EXPIRED if the 30 seconds passed, ORDER_NOT_AVAILABLE if it was "
                    + "cancelled or taken, RIDER_AT_CAPACITY if you already carry the maximum. Accepting twice is harmless.")
    public OfferActionResponse accept(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                      @PathVariable UUID offerId) {
        requireSelf(caller, id);
        return dispatch.accept(id, offerId);
    }

    @PostMapping("/{id}/offers/{offerId}/decline")
    @Operation(summary = "Decline an offer so it goes to the next rider immediately")
    public OfferActionResponse decline(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                       @PathVariable UUID offerId) {
        requireSelf(caller, id);
        return dispatch.decline(id, offerId);
    }

    private static void requireSelf(AuthUser caller, UUID pathId) {
        if (!caller.id().equals(pathId)) {
            throw ApiException.forbidden("FORBIDDEN", "You can only act for your own rider id");
        }
    }
}
