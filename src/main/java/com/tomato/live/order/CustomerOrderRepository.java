package com.tomato.live.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerOrderRepository extends JpaRepository<CustomerOrder, UUID> {

    @Override
    @EntityGraph(attributePaths = "items")
    Optional<CustomerOrder> findById(UUID id);

    List<CustomerOrder> findTop50ByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<CustomerOrder> findTop50ByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId);

    List<CustomerOrder> findTop50ByRiderIdOrderByCreatedAtDesc(UUID riderId);

    List<CustomerOrder> findTop50ByOrderByCreatedAtDesc();

    /**
     * Compare-and-set status change in ONE atomic statement: it only succeeds if the order is
     * still in the status we read. Returns 1 on success, 0 if someone else changed it first.
     * This is what stops two concurrent requests from both "winning" an illegal double transition.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update CustomerOrder o set o.status = :to, o.updatedAt = :now, o.cancelReason = :reason "
            + "where o.id = :id and o.status = :from")
    int transition(@Param("id") UUID id, @Param("from") OrderStatus from, @Param("to") OrderStatus to,
                   @Param("now") Instant now, @Param("reason") String reason);

    /** Payment success: PENDING -> PAID and PLACED -> ACCEPTED, atomically and only once. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update CustomerOrder o set o.paymentStatus = :paid, o.status = :accepted, o.updatedAt = :now "
            + "where o.id = :id and o.paymentStatus = :pending and o.status = :placed")
    int markPaidAndAccept(@Param("id") UUID id, @Param("now") Instant now,
                          @Param("paid") PaymentStatus paid, @Param("accepted") OrderStatus accepted,
                          @Param("pending") PaymentStatus pending, @Param("placed") OrderStatus placed);
}
