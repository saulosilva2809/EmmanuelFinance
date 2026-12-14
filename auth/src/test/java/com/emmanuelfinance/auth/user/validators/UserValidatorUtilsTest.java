package com.emmanuelfinance.auth.user.validators;

import com.emmanuelfinance.auth.user.UserRepository;
import com.emmanuelfinance.auth.user.UserTestDataBuilder;
import com.emmanuelfinance.auth.user.exceptions.AuthDomainException;
import com.emmanuelfinance.auth.user.exceptions.AuthErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Deve conferir as regras do cadastro")
class UserValidatorUtilsTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserValidatorUtils utils;

    @Nested
    @DisplayName("Cenários do validateEmail")
    class ValidateEmailTests {

        @Test
        @DisplayName("Deve aceitar um e-mail válido")
        void shouldAcceptAValidEmail() {
            assertDoesNotThrow(() -> utils.validateEmail(UserTestDataBuilder.EMAIL));
        }

        @Test
        @DisplayName("Deve recusar um e-mail sem formato válido")
        void shouldRejectAnInvalidEmail() {
            AuthDomainException exception = assertThrows(AuthDomainException.class, () -> utils.validateEmail("saulo@gmail"));

            assertEquals(AuthErrorCode.INVALID_EMAIL, exception.getErrorCode());
        }
    }

    @Nested
    @DisplayName("Cenários do verifyPassword")
    class VerifyPasswordTests {

        @Test
        @DisplayName("Deve aceitar a confirmação igual à senha")
        void shouldAcceptMatchingPasswords() {
            assertDoesNotThrow(() -> utils.verifyPassword(UserTestDataBuilder.STRONG_PASSWORD, UserTestDataBuilder.STRONG_PASSWORD));
        }

        @Test
        @DisplayName("Deve recusar a confirmação diferente da senha")
        void shouldRejectDifferentPasswords() {
            AuthDomainException exception = assertThrows(AuthDomainException.class,
                    () -> utils.verifyPassword(UserTestDataBuilder.STRONG_PASSWORD, "Outra017."));

            assertEquals(AuthErrorCode.PASSWORDS_DO_NOT_MATCH, exception.getErrorCode());
        }
    }

    @Nested
    @DisplayName("Cenários do verifyUserByEmail")
    class VerifyUserByEmailTests {

        @Test
        @DisplayName("Deve aceitar um e-mail que ainda não foi usado")
        void shouldAcceptANewEmail() {
            when(userRepository.existsByEmail(UserTestDataBuilder.EMAIL)).thenReturn(false);

            assertDoesNotThrow(() -> utils.verifyUserByEmail(UserTestDataBuilder.EMAIL));
        }

        @Test
        @DisplayName("Deve recusar um e-mail que já tem cadastro")
        void shouldRejectAnEmailAlreadyInUse() {
            when(userRepository.existsByEmail(UserTestDataBuilder.EMAIL)).thenReturn(true);

            AuthDomainException exception = assertThrows(AuthDomainException.class,
                    () -> utils.verifyUserByEmail(UserTestDataBuilder.EMAIL));

            assertEquals(AuthErrorCode.USER_ALREADY_EXISTS, exception.getErrorCode());
        }
    }
}
