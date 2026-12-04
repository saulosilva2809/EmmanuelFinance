package com.emmanuelfinance.account.utils;

import com.emmanuelfinance.account.Account;
import com.emmanuelfinance.account.AccountRepository;
import com.emmanuelfinance.account.AccountSelector;
import com.emmanuelfinance.account.dto.LockedAccountsDto;
import com.emmanuelfinance.account.exceptions.AccountDomainException;
import com.emmanuelfinance.account.exceptions.AccountErrorCode;
import com.emmanuelfinance.account.outbox.OutboxService;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
@Slf4j
public class AccountBalanceUtils {

    private final AccountSelector accountSelector;
    private final AccountRepository accountRepository;
    private final OutboxService outboxService;
    private final ProcessedEventService processedEventService;

    /**
     * Informa se um aviso já foi tratado e, se for novo, registra que ele foi.
     *
     * <p>Regras:
     * <ul>
     *     <li>O Kafka pode entregar o mesmo aviso mais de uma vez, e o saldo só pode mudar na primeira</li>
     *     <li>O registro é feito na mesma transação que muda o saldo</li>
     * </ul>
     *
     * @param eventId identificador do aviso
     *
     * @return verdadeiro quando o aviso já foi tratado e deve ser ignorado
     */
    public boolean alreadyProcessed(UUID eventId) {
        if (processedEventService.alreadyProcessed(eventId)) {
            log.warn("Aviso {} já processado, ignorado.", eventId);
            return true;
        }

        processedEventService.markAsProcessed(eventId);
        return false;
    }

    /**
     * Busca as contas que vão mudar de saldo e trava cada uma até o fim da transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>Outra mudança na mesma conta espera esta terminar e lê o saldo já atualizado</li>
     *     <li>As contas são travadas sempre na ordem do id, para duas transferências opostas não travarem uma à outra</li>
     *     <li>Uma conta repetida é buscada uma vez só</li>
     * </ul>
     *
     * @param accountIds ids das contas
     *
     * @return as contas travadas, com o saldo de antes da mudança
     */
    public LockedAccountsDto lock(UUID... accountIds) {
        Map<UUID, Account> accounts = new LinkedHashMap<>();
        Map<UUID, BigDecimal> balancesBefore = new LinkedHashMap<>();

        Stream.of(accountIds).distinct().sorted().forEach(accountId -> {
            Account account = accountSelector.getAccountByIdWithLock(accountId);
            accounts.put(accountId, account);
            balancesBefore.put(accountId, balanceOf(account));
        });

        return new LockedAccountsDto(accounts, balancesBefore);
    }

    /**
     * Recusa a mudança que deixaria alguma conta sem saldo.
     *
     * <p>Regras:
     * <ul>
     *     <li>É recusada a conta que terminar negativa e com menos do que tinha antes</li>
     *     <li>Vale o resultado final, então um saldo negativo no meio do cálculo não importa</li>
     *     <li>Uma conta que já está negativa continua podendo receber dinheiro</li>
     * </ul>
     *
     * @param locked contas travadas, já com o saldo novo
     *
     * @throws AccountDomainException caso o saldo seja insuficiente
     */
    public void checkBalances(LockedAccountsDto locked) {
        locked.accounts().forEach((accountId, account) -> {
            BigDecimal balance = balanceOf(account);

            if (balance.signum() < 0 && balance.compareTo(locked.balancesBefore().get(accountId)) < 0) {
                throw new AccountDomainException(AccountErrorCode.NOT_ENOUGH_BALANCE);
            }
        });
    }

    /**
     * Aplica uma movimentação no saldo da conta, sem salvar.
     *
     * <p>Regras:
     * <ul>
     *     <li>Receita soma no saldo e despesa subtrai</li>
     *     <li>Sem valor ou sem tipo, o saldo não muda</li>
     * </ul>
     *
     * @param account conta que terá o saldo alterado
     * @param amount valor da movimentação
     * @param type tipo da movimentação
     */
    public void apply(Account account, BigDecimal amount, TypeTransactionEnum type) {
        changeBalance(account, amount, type, TypeTransactionEnum.INCOME);
    }

    /**
     * Desfaz uma movimentação no saldo da conta, sem salvar.
     *
     * <p>Regras:
     * <ul>
     *     <li>Desfazer é o contrário de aplicar: a receita sai do saldo e a despesa volta para ele</li>
     *     <li>Sem valor ou sem tipo, o saldo não muda</li>
     * </ul>
     *
     * @param account conta que terá o saldo alterado
     * @param amount valor da movimentação
     * @param type tipo da movimentação
     */
    public void revert(Account account, BigDecimal amount, TypeTransactionEnum type) {
        changeBalance(account, amount, type, TypeTransactionEnum.EXPENSE);
    }

    /**
     * Move um valor de uma conta para outra, sem salvar.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor sai da primeira conta e entra na segunda</li>
     * </ul>
     *
     * @param from conta de onde o valor sai
     * @param to conta onde o valor entra
     * @param amount valor movido
     */
    public void moveBetween(Account from, Account to, BigDecimal amount) {
        apply(from, amount, TypeTransactionEnum.EXPENSE);
        apply(to, amount, TypeTransactionEnum.INCOME);
    }

    /**
     * Salva várias contas alteradas.
     *
     * <p>Regras:
     * <ul>
     *     <li>A mesma conta pode aparecer mais de uma vez em uma alteração, e é salva uma vez só</li>
     * </ul>
     *
     * @param accounts contas alteradas
     */
    public void saveAll(Account... accounts) {
        Stream.of(accounts).distinct().forEach(this::saveAndRecordChange);
    }

    /**
     * Salva a conta no Postgres e registra a mudança no Outbox.
     *
     * <p>Regras:
     * <ul>
     *     <li>A conta é gravada na hora, para o registro levar os dados atualizados</li>
     *     <li>O registro no Outbox faz o Mongo refletir o novo saldo</li>
     * </ul>
     *
     * @param account conta alterada
     */
    public void saveAndRecordChange(Account account) {
        accountRepository.saveAndFlush(account);
        outboxService.accountBalanceChanged(account);
    }

    /**
     * Soma ou subtrai o valor do saldo atual.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor é somado quando o tipo é o informado como o que soma, e subtraído no outro caso</li>
     *     <li>Conta sem saldo atual é tratada como zerada</li>
     * </ul>
     *
     * @param account conta que terá o saldo alterado
     * @param amount valor da movimentação
     * @param type tipo da movimentação
     * @param typeThatAdds tipo que soma no saldo
     */
    private void changeBalance(Account account, BigDecimal amount, TypeTransactionEnum type,
                               TypeTransactionEnum typeThatAdds) {
        if (amount == null || type == null) {
            return;
        }

        BigDecimal balance = balanceOf(account);
        account.setCurrentBalance(type == typeThatAdds ? balance.add(amount) : balance.subtract(amount));
    }

    /**
     * Devolve o saldo atual da conta.
     *
     * <p>Regras:
     * <ul>
     *     <li>Conta sem saldo atual é tratada como zerada</li>
     * </ul>
     *
     * @param account conta consultada
     *
     * @return o saldo atual
     */
    private BigDecimal balanceOf(Account account) {
        return Objects.requireNonNullElse(account.getCurrentBalance(), BigDecimal.ZERO);
    }
}
