package com.emmanuelfinance.auth.user.services;

import com.emmanuelfinance.auth.keycloak.exceptions.ErrorCreatingKeycloakUser;
import com.emmanuelfinance.auth.user.User;
import com.emmanuelfinance.auth.user.UserRepository;
import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
import com.emmanuelfinance.auth.user.dto.ResponseUserDTO;
import com.emmanuelfinance.auth.user.exceptions.AuthDomainException;
import com.emmanuelfinance.auth.user.exceptions.AuthErrorCode;
import com.emmanuelfinance.auth.user.UserTestDataBuilder;
import com.emmanuelfinance.auth.user.validators.UserValidator;
import com.emmanuelfinance.auth.user.validators.UserValidatorUtils;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Deve cadastrar e buscar usuários")
class UserServiceTest {

    private UserService userService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private Keycloak keycloak;

    @Mock
    private RealmResource realmResource;

    @Mock
    private UsersResource usersResource;

    @Mock
    private UserResource userResource;

    @Mock
    private Response response;

    private final String realmName = "emmanuelfinance";

    @BeforeEach
    void setUp() {
        // as regras do cadastro moram nos utils e no validador: eles entram de verdade, com os mesmos mocks do banco e do keycloak,
        // para o teste continuar cobrindo a senha, o e-mail repetido e a criação no keycloak
        UserServiceUtils utils = new UserServiceUtils(userRepository, keycloak);
        UserValidator userValidator = new UserValidator(new UserValidatorUtils(userRepository));
        userService = new UserService(userRepository, keycloak, utils, userValidator);

        lenient().when(keycloak.realm(any())).thenReturn(realmResource);
        lenient().when(realmResource.users()).thenReturn(usersResource);
        lenient().when(usersResource.get(anyString())).thenReturn(userResource);
    }

    @Nested
    @DisplayName("Cenários do create")
    class CreateTests {

        @Test
        @DisplayName("Deve recusar o cadastro quando as senhas não batem")
        void shouldThrowExceptionWhenPasswordsDoNotMatch() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO(UserTestDataBuilder.EMAIL, "Camila017.", "Camila018.");

            AuthDomainException exception = assertThrows(AuthDomainException.class, () -> {
                userService.create(userDTO);
            });

            assertEquals(AuthErrorCode.PASSWORDS_DO_NOT_MATCH, exception.getErrorCode());

            verifyNoInteractions(keycloak);
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Deve recusar o cadastro quando o e-mail já existe")
        void shouldThrowExceptionWhenEmailAlreadyExists() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO();
            when(userRepository.existsByEmail(userDTO.email())).thenReturn(true);

            AuthDomainException exception = assertThrows(AuthDomainException.class, () -> {
                userService.create(userDTO);
            });

            assertEquals(AuthErrorCode.USER_ALREADY_EXISTS, exception.getErrorCode());

            verifyNoInteractions(keycloak);
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Deve criar o usuário no Keycloak e no banco")
        void shouldCreateUserInKeycloakAndLocalDatabaseSuccessfully() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO();
            String userId = UUID.randomUUID().toString();

            when(userRepository.existsByEmail(userDTO.email())).thenReturn(false);
            when(usersResource.create(any(UserRepresentation.class))).thenReturn(response);
            when(response.getStatus()).thenReturn(201);
            when(response.getLocation()).thenReturn(URI.create("http://localhost:8080/admin/realms/realm/users/" + userId));
            when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

            ResponseUserDTO result = userService.create(userDTO);

            assertNotNull(result);
            assertEquals(userDTO.email(), result.email());

            verify(usersResource, times(1)).create(any(UserRepresentation.class));
            verify(userRepository, times(1)).save(any(User.class));
            verify(usersResource, never()).get(any()); // garante não ter feito rollback
        }

        @Test
        @DisplayName("Deve recusar o cadastro quando o Keycloak devolve erro")
        void shouldThrowExceptionWhenKeycloakReturnsErrorStatus() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO();

            when(userRepository.existsByEmail(userDTO.email())).thenReturn(false);

            // simula um erro 400 no keycloak
            when(usersResource.create(any(UserRepresentation.class))).thenReturn(response);
            when(response.getStatus()).thenReturn(400);
            when(response.readEntity(String.class)).thenReturn("Bad Request: invalid data");

            assertThrows(ErrorCreatingKeycloakUser.class, () -> {
                userService.create(userDTO);
            });

            verify(usersResource, times(1)).create(any(UserRepresentation.class));
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Deve apagar o usuário do Keycloak quando o banco falha")
        void shouldRollbackKeycloakUserWhenDatabaseFails() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO();
            String userId = UUID.randomUUID().toString();

            when(userRepository.existsByEmail(userDTO.email())).thenReturn(false);

            // keycloak aceita a criação
            when(usersResource.create(any(UserRepresentation.class))).thenReturn(response);
            when(response.getStatus()).thenReturn(201);
            when(response.getLocation()).thenReturn(URI.create("http://localhost:8080/admin/realms/realm/users/" + userId));

            // banco de dados local lança erro ao salvar
            when(userRepository.save(any(User.class))).thenThrow(new RuntimeException("Erro de conexão com o banco local"));

            assertThrows(RuntimeException.class, () -> {
                userService.create(userDTO);
            });

            // garante que removou o usuário do keycloak
            verify(usersResource, times(1)).get(userId);
            verify(userResource, times(1)).remove();
        }

        @Test
        @DisplayName("Deve recusar o cadastro com e-mail sem formato válido, antes de chamar o Keycloak")
        void shouldRejectAnInvalidEmail() {
            CreateUserDTO userDTO = UserTestDataBuilder.createDTO("saulo@gmail", UserTestDataBuilder.STRONG_PASSWORD, UserTestDataBuilder.STRONG_PASSWORD);

            AuthDomainException exception = assertThrows(AuthDomainException.class, () -> userService.create(userDTO));

            assertEquals(AuthErrorCode.INVALID_EMAIL, exception.getErrorCode());
            verifyNoInteractions(keycloak);
            verify(userRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("Cenários do findById")
    class FindByIdTests {

        @Test
        @DisplayName("Não deve deixar um usuário ver os dados de outro")
        void shouldNotLetAUserReadAnotherUser() {
            AuthDomainException exception = assertThrows(AuthDomainException.class,
                    () -> userService.findById(UUID.randomUUID(), UUID.randomUUID()));

            assertEquals(AuthErrorCode.USER_NOT_FOUND, exception.getErrorCode());
            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("Deve devolver os dados do próprio usuário")
        void shouldReturnTheRequesterOwnData() {
            UUID id = UUID.randomUUID();
            User user = new User();
            user.setId(id);
            user.setEmail("dono@teste.com");
            when(userRepository.findById(id)).thenReturn(Optional.of(user));

            assertEquals(id, userService.findById(id, id).uuid());
        }
    }
}
