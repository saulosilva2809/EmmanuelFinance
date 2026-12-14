package com.emmanuelfinance.auth.user.validators;

import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserValidator {

    private final UserValidatorUtils utils;

    public final CreateValidations create = new CreateValidations();

    public class CreateValidations {
        public void validate(CreateUserDTO data) {
            utils.verifyUserByEmail(data.email());
            utils.validateEmail(data.email());
            utils.verifyPassword(data.password(), data.confirmPassword());
        }
    }
}
