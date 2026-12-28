package com.shashank.ecommerce.product.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;

/** Has no stock: that changes only through inventory, orders, payments and refunds. */
@Data
public class UpdateProductRequestDto {

    @NotBlank(message = "Product name is required")
    @Size(
            min = 2,
            max = 100,
            message = "Product name must be between 2 and 100 characters"
    )
    private String name;

    @Size(
            max = 1000,
            message = "Description cannot exceed 1000 characters"
    )
    private String description;

    @NotNull(message = "Price is required")
    @Positive(message = "Price must be greater than 0")
    @DecimalMax(value = "9999999999.99", message = "Price cannot exceed 9999999999.99")
    private BigDecimal price;

    @Size(
            max = 100,
            message = "Brand cannot exceed 100 characters"
    )
    private String brand;

    private String imageUrl;

    @NotNull(message = "Category ID is required")
    private Long categoryId;
}
