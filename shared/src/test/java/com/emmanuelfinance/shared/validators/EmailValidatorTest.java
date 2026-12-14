package com.emmanuelfinance.shared.validators;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Deve conferir o formato do e-mail")
class EmailValidatorTest {

    @Nested
    @DisplayName("Cenários do isValid")
    class IsValidTests {

        @ParameterizedTest(name = "\"{0}\"")
        @ValueSource(strings = {
                "saulo@gmail.com",
                "saulo.silva+financas@empresa.com.br",
                "a_b-c@sub-dominio.io",
                "  saulo@gmail.com  "
        })
        @DisplayName("Deve aceitar e-mails com formato válido")
        void shouldAcceptValidEmails(String email) {
            assertTrue(EmailValidator.isValid(email));
        }

        @ParameterizedTest(name = "\"{0}\"")
        @ValueSource(strings = {
                "",
                "saulo",
                "saulo@",
                "@gmail.com",
                "saulo@gmail",
                "saulo@@gmail.com",
                "saulo@gmail..com",
                ".saulo@gmail.com",
                "saulo.@gmail.com",
                "sa..ulo@gmail.com",
                "saulo@-gmail.com",
                "saulo@gmail.c",
                "saulo@gmail.123",
                "sau lo@gmail.com"
        })
        @DisplayName("Deve recusar e-mails sem formato válido")
        void shouldRejectInvalidEmails(String email) {
            assertFalse(EmailValidator.isValid(email));
        }

        @Test
        @DisplayName("Deve recusar e-mail nulo")
        void shouldRejectNull() {
            assertFalse(EmailValidator.isValid(null));
        }

        @Test
        @DisplayName("Deve recusar a parte antes do @ com mais de 64 caracteres")
        void shouldRejectATooLongLocalPart() {
            assertFalse(EmailValidator.isValid("a".repeat(65) + "@gmail.com"));
        }
    }
}
