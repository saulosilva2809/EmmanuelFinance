package com.emmanuelfinance.auth.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateUserDTO(
        @NotBlank(message = "The first name is required")
        String firstName,

        @NotBlank(message = "The last name is required")
        String lastName,

        @NotBlank(message = "The email is required")
        String email,

        @NotBlank(message = "The password is required")
        @Size(min = 8, max = 64, message = "The password must have between 8 and 64 characters")
        @Pattern(regexp = "(?s).*[A-Z].*", message = "The password must have at least one uppercase letter")
        @Pattern(regexp = "(?s).*[a-z].*", message = "The password must have at least one lowercase letter")
        @Pattern(regexp = "(?s).*[0-9].*", message = "The password must have at least one number")
        @Pattern(regexp = "(?s).*[^A-Za-z0-9].*", message = "The password must have at least one symbol")
        String password,

        @NotBlank(message = "The confirm password is required")
        String confirmPassword
) {}
