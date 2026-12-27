package com.shashank.ecommerce.order.repository;

import com.shashank.ecommerce.order.entity.Order;
import com.shashank.ecommerce.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByUserId(Long userId);

    Optional<Order> findByOrderNumber(String orderNumber);

    boolean existsByOrderNumber(String orderNumber);

    boolean existsByIdAndUserId(Long id, Long userId);

    boolean existsByCouponCode(String couponCode);

    long countByStatus(OrderStatus status);

    // Cash on delivery is paid later, so those orders are left out
    @Query("""
        SELECT o.id
        FROM Order o
        WHERE o.status = com.shashank.ecommerce.order.entity.OrderStatus.PENDING
          AND o.createdAt < :cutoff
          AND NOT EXISTS (
              SELECT p.id
              FROM Payment p
              WHERE p.order = o
                AND p.method = com.shashank.ecommerce.payment.entity.PaymentMethod.COD
          )
        ORDER BY o.id
        """)
    List<Long> findUnpaidOrderIdsCreatedBefore(
            @Param("cutoff") LocalDateTime cutoff
    );

    // Makes other changes to the same order wait until this one finishes
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);
}
