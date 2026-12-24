package com.shashank.ecommerce.order.repository;

import com.shashank.ecommerce.order.entity.Order;
import com.shashank.ecommerce.order.entity.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByUserId(Long userId);

    Optional<Order> findByOrderNumber(String orderNumber);

    boolean existsByOrderNumber(String orderNumber);

    boolean existsByIdAndUserId(Long id, Long userId);

    long countByStatus(OrderStatus status);
}