package com.emmanuelfinance.auth.user.validators;

import com.emmanuelfinance.auth.user.UserTestDataBuilder;
import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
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
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Deve juntar as regras de cada operação do usuário")
class UserValidatorTest {

    @Mock
    private UserValidatorUtils utils;

    @InjectMocks
    private UserValidator userValidator;

    @Nested
    @DisplayName("Cenários do create")
    class CreateTests {

        @Test
        @DisplayName("Deve conferir o e-mail repetido, o formato do e-mail e a confirmação da senha")
        void shouldRunEveryCreateRule() {
            CreateUserDTO data = UserTestDataBuilder.createDTO();

            userValidator.create.validate(data);

            verify(utils).verifyUserByEmail(data.email());
            verify(utils).validateEmail(data.email());
            verify(utils).verifyPassword(data.password(), data.confirmPassword());
        }

        @Test
        @DisplayName("Deve parar na primeira regra que falhar")
        void shouldStopAtTheFirstFailure() {
            CreateUserDTO data = UserTestDataBuilder.createDTO();
            doThrow(new AuthDomainException(AuthErrorCode.INVALID_EMAIL)).when(utils).validateEmail(data.email());

            assertThrows(AuthDomainException.class, () -> userValidator.create.validate(data));

            verify(utils, never()).verifyPassword(any(), any());
        }
    }
}
