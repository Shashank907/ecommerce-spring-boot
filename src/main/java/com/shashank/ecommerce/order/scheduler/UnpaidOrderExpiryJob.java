package com.shashank.ecommerce.order.scheduler;

import com.shashank.ecommerce.order.repository.OrderRepository;
import com.shashank.ecommerce.order.service.OrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/** Cancels orders that were never paid, so they do not hold stock forever. */
@Component
@Slf4j
public class UnpaidOrderExpiryJob {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final Duration expireAfter;

    public UnpaidOrderExpiryJob(
            OrderRepository orderRepository,
            OrderService orderService,
            @Value("${orders.unpaid.expire-after}") Duration expireAfter) {

        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.expireAfter = expireAfter;
    }

    // Not @Transactional: each order is cancelled in its own transaction
    @Scheduled(fixedDelayString = "${orders.unpaid.check-interval}")
    public void cancelExpiredOrders() {

        List<Long> orderIds = orderRepository.findUnpaidOrderIdsCreatedBefore(
                LocalDateTime.now().minus(expireAfter)
        );

        int cancelled = 0;
        int failed = 0;

        for (Long orderId : orderIds) {

            try {
                if (orderService.cancelUnpaidOrder(orderId)) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.error("Could not cancel expired order {}", orderId, e);
            }
        }

        if (!orderIds.isEmpty()) {
            log.info(
                    "Expired unpaid orders: {} cancelled, {} failed",
                    cancelled,
                    failed
            );
        }
    }
}
