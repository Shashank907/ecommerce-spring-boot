package com.shashank.ecommerce.order.service;

import com.shashank.ecommerce.order.dto.OrderDto;
import com.shashank.ecommerce.order.entity.OrderStatus;

import java.util.List;

public interface OrderService {

    OrderDto createOrder(Long userId, String couponCode);

    OrderDto getOrderById(Long userId, Long orderId);

    List<OrderDto> getUserOrders(Long userId);

    List<OrderDto> getAllOrders();

    void cancelOrder(Long userId, Long orderId);

    /** Returns false if the order was paid, cancelled or set to cash on delivery meanwhile. */
    boolean cancelUnpaidOrder(Long orderId);

    void updateOrderStatus(Long orderId, OrderStatus newStatus);


}