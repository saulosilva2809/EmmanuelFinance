package com.emmanuelfinance.auth.user.services;

import com.emmanuelfinance.auth.keycloak.exceptions.ErrorCreatingKeycloakUser;
import com.emmanuelfinance.auth.user.User;
import com.emmanuelfinance.auth.user.UserRepository;
import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
import com.emmanuelfinance.auth.user.dto.ResponseUserDTO;
import com.emmanuelfinance.auth.user.exceptions.AuthDomainException;
import com.emmanuelfinance.auth.user.exceptions.AuthErrorCode;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceUtils {

    private final UserRepository userRepository;
    private final Keycloak keycloak;

    @Value("${keycloak.realm}")
    private String realm;

    public ResponseUserDTO userAsDTO(User user) {
        return new ResponseUserDTO(
                user.getId(),
                user.getFirstName(),
                user.getLastName(),
                user.getEmail(),
                user.getCreatedAt(),
                user.getUpdatedAt()
        );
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

    public String createUserInKeycloak(CreateUserDTO data) {
        // configura os dados do usuário
        UserRepresentation kcUser = new UserRepresentation();

        kcUser.setUsername(data.email());
        kcUser.setFirstName(data.firstName());
        kcUser.setLastName(data.lastName());
        kcUser.setEmail(data.email());
        kcUser.setEnabled(true);
        kcUser.setEmailVerified(true);

        // configura a senha do usuário
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(data.password());
        credential.setTemporary(false);
        kcUser.setCredentials(Collections.singletonList(credential));

        // faz a request
        UsersResource usersResource = keycloak.realm(realm).users();
        Response response = usersResource.create(kcUser);

        if (response.getStatus() != 201) {
            String errorMessage = response.readEntity(String.class);
            throw new ErrorCreatingKeycloakUser(HttpStatus.valueOf(
                    response.getStatus()),
                    errorMessage
            );
        }

        String path = response.getLocation().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
