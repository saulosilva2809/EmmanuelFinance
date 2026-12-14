package com.emmanuelfinance.auth.user.validators;

import com.emmanuelfinance.auth.user.UserRepository;
import com.emmanuelfinance.auth.user.exceptions.AuthDomainException;
import com.emmanuelfinance.auth.user.exceptions.AuthErrorCode;
import com.emmanuelfinance.shared.validators.EmailValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserValidatorUtils {

    private final UserRepository userRepository;

    public void validateEmail(String email) {
        if (!EmailValidator.isValid(email)) {
            throw new AuthDomainException(AuthErrorCode.INVALID_EMAIL);
        }
    }

    public void verifyPassword(String password, String confirmPassword) {
        if (!password.equals(confirmPassword)) {
            throw new AuthDomainException(AuthErrorCode.PASSWORDS_DO_NOT_MATCH);
        }
    }

    public void verifyUserByEmail(String email) {
        if (userRepository.existsByEmail(email)) {
            throw new AuthDomainException(AuthErrorCode.USER_ALREADY_EXISTS);
        }
    }
}
