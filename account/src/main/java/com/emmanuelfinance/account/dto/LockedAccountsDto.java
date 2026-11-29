package com.emmanuelfinance.account.dto;

import com.emmanuelfinance.account.Account;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Contas travadas para uma mudança de saldo, com o saldo que cada uma tinha antes dela.
 *
 * @param accounts contas por id
 * @param balancesBefore saldo de cada conta no momento em que foi travada
 */
public record LockedAccountsDto(
        Map<UUID, Account> accounts,
        Map<UUID, BigDecimal> balancesBefore
) {
    /**
     * Devolve uma das contas travadas.
     *
     * @param accountId id da conta
     *
     * @return a conta travada
     */
    public Account get(UUID accountId) {
        return accounts.get(accountId);
    }
}
