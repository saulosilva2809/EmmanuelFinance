package com.emmanuelfinance.auth.user.dto;

import com.emmanuelfinance.auth.user.UserTestDataBuilder;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Deve validar os dados do cadastro")
class CreateUserDTOTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private Set<String> passwordErrors(String password) {
        return validator.validate(UserTestDataBuilder.createDTOWithPassword(password)).stream()
                .filter(violation -> violation.getPropertyPath().toString().equals("password"))
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }

    @Nested
    @DisplayName("Cenários da senha")
    class PasswordTests {

        @Test
        @DisplayName("Deve aceitar uma senha com tamanho, maiúscula, minúscula, número e símbolo")
        void shouldAcceptAStrongPassword() {
            assertTrue(validator.validate(UserTestDataBuilder.createDTO()).isEmpty());
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(delimiter = '|', value = {
                "Ab1.     | The password must have between 8 and 64 characters",
                "camila017. | The password must have at least one uppercase letter",
                "CAMILA017. | The password must have at least one lowercase letter",
                "Camilaaaa. | The password must have at least one number",
                "Camila0170 | The password must have at least one symbol"
        })
        @DisplayName("Deve recusar a senha fraca e dizer o que falta")
        void shouldRejectAWeakPasswordWithTheReason(String password, String expectedMessage) {
            assertEquals(Set.of(expectedMessage), passwordErrors(password.trim()));
        }

        @Test
        @DisplayName("Deve recusar a senha com mais de 64 caracteres")
        void shouldRejectATooLongPassword() {
            String password = "Aa1." + "a".repeat(61);

            assertEquals(Set.of("The password must have between 8 and 64 characters"), passwordErrors(password));
        }

        @Test
        @DisplayName("Deve listar todos os motivos de uma vez")
        void shouldListEveryReasonAtOnce() {
            assertEquals(Set.of(
                    "The password must have between 8 and 64 characters",
                    "The password must have at least one uppercase letter",
                    "The password must have at least one number",
                    "The password must have at least one symbol"
            ), passwordErrors("abc"));
        }
    }
}
