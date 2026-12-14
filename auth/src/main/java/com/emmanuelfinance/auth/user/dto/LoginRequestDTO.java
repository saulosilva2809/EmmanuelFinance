package com.emmanuelfinance.auth.user.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequestDTO(
        @NotBlank(message = "The email is required")
        String email,

        @NotBlank(message = "The password is required")
        String password
) {}
