package com.shashank.ecommerce.auth.dto;

import com.shashank.ecommerce.auth.validation.MaxBytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

@Data
public class SignupRequest {

    @NotBlank(message = "Name is required")
    private String name;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email")
    private String email;

    @NotBlank(message = "Password is required")
    @Size(min = 6, message = "Password must be at least 6 characters")
    @MaxBytes(value = 72, message = "Password cannot be more than 72 bytes")
    @ToString.Exclude
    private String password;

    @Size(max = 15, message = "Phone cannot exceed 15 characters")
    private String phone;
}