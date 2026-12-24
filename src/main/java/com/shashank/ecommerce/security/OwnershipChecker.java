package com.shashank.ecommerce.security;

import com.shashank.ecommerce.order.repository.OrderRepository;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Decides whether the logged-in user may access the user id
 * or order id in the URL. Admins may access everything.
 */
@Component
@RequiredArgsConstructor
public class OwnershipChecker {

    private final OrderRepository orderRepository;

    public boolean canAccessUser(Authentication authentication, String userId) {

        User user = getLoggedInUser(authentication);

        if (user == null) {
            return false;
        }

        return isAdmin(user) || user.getId().equals(parseId(userId));
    }

    public boolean canAccessOrder(Authentication authentication, String orderId) {

        User user = getLoggedInUser(authentication);

        if (user == null) {
            return false;
        }

        if (isAdmin(user)) {
            return true;
        }

        Long id = parseId(orderId);

        return id != null
                && orderRepository.existsByIdAndUserId(id, user.getId());
    }

    private User getLoggedInUser(Authentication authentication) {

        // Without a valid token the principal is not a CustomUserDetails
        if (authentication != null
                && authentication.getPrincipal() instanceof CustomUserDetails details) {
            return details.getUser();
        }

        return null;
    }

    private boolean isAdmin(User user) {
        return user.getRole() == Role.ADMIN;
    }

    private Long parseId(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
