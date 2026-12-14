package com.emmanuelfinance.auth.user;

import com.emmanuelfinance.auth.user.services.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(UserController.class)
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@DisplayName("Deve receber o cadastro e o login")
class UserControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private UserService userService;

    @MockBean
    private RestTemplate restTemplate;

    @MockBean
    private JpaMetamodelMappingContext jpaMetamodelMappingContext;

    @Nested
    @DisplayName("Cenários do POST /auth/users")
    class CreateTests {

        @Test
        @DisplayName("Deve responder 400 dizendo o que falta na senha, sem chamar o serviço")
        void shouldReturn400WithThePasswordReasons() throws Exception {
            mockMvc.perform(post("/auth/users")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(UserTestDataBuilder.createDTOWithPassword("camila017"))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[*].field", hasItem("password")))
                    .andExpect(jsonPath("$.errors[*].message", containsInAnyOrder(
                            "The password must have at least one uppercase letter",
                            "The password must have at least one symbol"
                    )));

            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("Deve responder 201 com uma senha forte")
        void shouldReturn201WithAStrongPassword() throws Exception {
            mockMvc.perform(post("/auth/users")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(UserTestDataBuilder.createDTO())))
                    .andExpect(status().isCreated());

            verify(userService).create(UserTestDataBuilder.createDTO());
        }
    }

    @Nested
    @DisplayName("Cenários do POST /auth/login")
    class LoginTests {

        @Test
        @DisplayName("Deve responder 400 com os campos em branco, sem chamar o Keycloak")
        void shouldReturn400WhenFieldsAreBlank() throws Exception {
            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(UserTestDataBuilder.loginDTO("", ""))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[*].field", containsInAnyOrder("email", "password")));

            verifyNoInteractions(restTemplate);
        }

        @Test
        @DisplayName("Deve pedir o token ao Keycloak quando os campos estiverem preenchidos")
        void shouldAskKeycloakForTheToken() throws Exception {
            when(restTemplate.postForEntity(anyString(), any(), eq(String.class)))
                    .thenReturn(ResponseEntity.ok("{\"access_token\":\"token\"}"));

            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    UserTestDataBuilder.loginDTO(UserTestDataBuilder.EMAIL, UserTestDataBuilder.STRONG_PASSWORD))))
                    .andExpect(status().isOk());

            verify(restTemplate).postForEntity(anyString(), any(), eq(String.class));
        }
    }
}
