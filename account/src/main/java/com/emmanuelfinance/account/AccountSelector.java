package com.emmanuelfinance.account;

import com.emmanuelfinance.account.exceptions.AccountDomainException;
import com.emmanuelfinance.account.exceptions.AccountErrorCode;
import com.emmanuelfinance.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AccountSelector {

    private final AccountRepository accountRepository;
    private final SecurityUtils securityUtils;

    // procura conta pelo id e o userId
    public Account getAccountByIdAndUserId(UUID accountId) {
        UUID userId = securityUtils.getCurrentUserId();

        return accountRepository.findByIdAndUserIdAndDeletedFalse(accountId, userId)
                .orElseThrow(() -> new AccountDomainException(AccountErrorCode.ACCOUNT_NOT_FOUND));
    }

    // procura conta pelo id e o userId, incluindo contas deletadas
    public Account getAccountByIdIncludingDeleted(UUID accountId) {
        UUID userId = securityUtils.getCurrentUserId();

        Account account = accountRepository.findIncludingDeletedByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new AccountDomainException(AccountErrorCode.ACCOUNT_NOT_FOUND));

        return account;
    }

    // procura a conta pelo id e trava a linha até o fim da transação, para ninguém mexer no saldo ao mesmo tempo
    public Account getAccountByIdWithLock(UUID accountId) {
        Account account = accountRepository.findForUpdateById(accountId)
                .orElseThrow(() -> new AccountDomainException(AccountErrorCode.ACCOUNT_NOT_FOUND));

        return account;
    }
}
