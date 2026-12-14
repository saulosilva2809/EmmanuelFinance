package com.emmanuelfinance.auth.user.dto;

import com.emmanuelfinance.auth.user.UserTestDataBuilder;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Deve validar os dados do login")
class LoginRequestDTOTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Nested
    @DisplayName("Cenários dos campos obrigatórios")
    class RequiredFieldsTests {

        @Test
        @DisplayName("Deve aceitar e-mail e senha preenchidos, sem conferir a força da senha")
        void shouldAcceptFilledFields() {
            assertTrue(validator.validate(UserTestDataBuilder.loginDTO(UserTestDataBuilder.EMAIL, "123")).isEmpty());
        }

        @Test
        @DisplayName("Deve recusar e-mail e senha em branco, dizendo qual campo falta")
        void shouldRejectBlankFields() {
            Set<String> fields = validator.validate(UserTestDataBuilder.loginDTO(" ", null)).stream()
                    .map(ConstraintViolation::getPropertyPath)
                    .map(Object::toString)
                    .collect(Collectors.toSet());

            assertEquals(Set.of("email", "password"), fields);
        }
    }
}
