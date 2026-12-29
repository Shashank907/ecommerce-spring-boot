package com.shashank.ecommerce.cart.service;

import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.dto.CartItemDto;
import com.shashank.ecommerce.cart.dto.UpdateCartItemRequestDto;

import java.util.List;

public interface CartItemService {

    CartItemDto addItem(Long userId, AddCartItemRequestDto request);

    List<CartItemDto> getCartItems(Long userId);

    /** Sets the quantity. It does not add to the current one. */
    CartItemDto updateItemQuantity(
            Long userId,
            Long itemId,
            UpdateCartItemRequestDto request);

    void removeItem(Long userId, Long itemId);
}