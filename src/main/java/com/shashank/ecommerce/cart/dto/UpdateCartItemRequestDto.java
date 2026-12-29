package com.shashank.ecommerce.cart.dto;

import com.shashank.ecommerce.cart.entity.CartItem;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.Range;
import lombok.Data;

@Data
public class UpdateCartItemRequestDto {

    @NotNull(message = "Quantity is required")
    @Range(
            min = CartItem.MIN_QUANTITY,
            max = CartItem.MAX_QUANTITY,
            message = "Quantity must be between {min} and {max}"
    )
    private Integer quantity;
}
