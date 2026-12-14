package com.emmanuelfinance.auth.user;

import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
import com.emmanuelfinance.auth.user.dto.LoginRequestDTO;

public class UserTestDataBuilder {

    public static final String EMAIL = "sauloteste@gmail.com";
    public static final String STRONG_PASSWORD = "Camila017.";

    public static CreateUserDTO createDTO(String email, String password, String confirmPassword) {
        return new CreateUserDTO("Saulo", "Emmanuel", email, password, confirmPassword);
    }

    public static CreateUserDTO createDTOWithPassword(String password) {
        return createDTO(EMAIL, password, password);
    }

    public static CreateUserDTO createDTO() {
        return createDTOWithPassword(STRONG_PASSWORD);
    }

    public static LoginRequestDTO loginDTO(String email, String password) {
        return new LoginRequestDTO(email, password);
    }
}
