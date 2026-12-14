package com.emmanuelfinance.auth.user.services;

import com.emmanuelfinance.auth.user.User;
import com.emmanuelfinance.auth.user.UserRepository;
import com.emmanuelfinance.auth.user.dto.CreateUserDTO;
import com.emmanuelfinance.auth.user.dto.ResponseUserDTO;
import com.emmanuelfinance.auth.user.exceptions.*;
import com.emmanuelfinance.auth.user.validators.UserValidator;
import com.emmanuelfinance.shared.dto.UserSummaryDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final Keycloak keycloak;
    private final UserServiceUtils utils;
    private final UserValidator userValidator;

    @Value("${keycloak.realm}")
    private String realm;

    @Transactional
    public ResponseUserDTO create(CreateUserDTO data) {
        userValidator.create.validate(data);

        String keycloakUserId = utils.createUserInKeycloak(data);

        try {
            User newUser = new User();
            newUser.setId(UUID.fromString(keycloakUserId));
            newUser.setFirstName(data.firstName());
            newUser.setLastName(data.lastName());
            newUser.setEmail(data.email());

            User savedUser = userRepository.save(newUser);
            return utils.userAsDTO(savedUser);

        } catch (Exception e) {
            log.error("Falha ao persistir usuário localmente, revertendo criação no Keycloak (id={})", keycloakUserId, e);
            try {
                keycloak.realm(realm).users().get(keycloakUserId).remove();
                log.info("Rollback Keycloak: usuário {} removido devido a falha no banco local.", keycloakUserId);
            } catch (Exception rollbackException) {
                e.addSuppressed(rollbackException);
                log.error("Falha ao reverter criação do usuário {} no Keycloak", keycloakUserId, rollbackException);
            }
            throw e;
        }
    }
    
    public UserSummaryDTO findById(UUID id, UUID requesterId) {
        // cada um só enxerga os próprios dados, e para os outros a resposta é a mesma de um id que não existe
        if (!id.equals(requesterId)) {
            throw new AuthDomainException(AuthErrorCode.USER_NOT_FOUND);
        }

        User user = userRepository.findById(id)
                .orElseThrow(() -> new AuthDomainException(AuthErrorCode.USER_NOT_FOUND));

        return new UserSummaryDTO(user.getId(), user.getEmail());
    }
}
