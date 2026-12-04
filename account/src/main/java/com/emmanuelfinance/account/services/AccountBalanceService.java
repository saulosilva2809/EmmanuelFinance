package com.emmanuelfinance.account.services;

import com.emmanuelfinance.account.Account;
import com.emmanuelfinance.account.outbox.OutboxService;
import com.emmanuelfinance.account.utils.AccountBalanceUtils;
import com.emmanuelfinance.account.dto.LockedAccountsDto;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionUpdatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferDeletedAndRestoreEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferUpdatedEventDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Atualiza o saldo das contas a partir dos avisos de transações e transferências.
 *
 * <p>Regras gerais:
 * <ul>
 *     <li>Cada aviso muda o saldo uma única vez, mesmo que chegue repetido</li>
 *     <li>Criar e restaurar aplicam o valor, excluir desfaz, e alterar desfaz o antigo e aplica o novo</li>
 *     <li>Cada conta alterada é salva e registrada no Outbox na mesma transação</li>
 *     <li>As contas ficam travadas enquanto mudam, então duas movimentações não usam o mesmo saldo</li>
 *     <li>A mudança que deixaria uma conta sem saldo é recusada e nada é gravado</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AccountBalanceService {

    private final AccountBalanceUtils utils;
    private final OutboxService outboxService;

    /**
     * Aplica no saldo uma transação criada.
     *
     * <p>Regras:
     * <ul>
     *     <li>Receita soma no saldo e despesa subtrai</li>
     *     <li>Depois de aplicar, o transaction é avisado de que o saldo mudou, para marcar a transação como paga</li>
     * </ul>
     *
     * @param event aviso da transação criada
     */
    @Transactional
    public void updateBalanceFromTransaction(TransactionCreatedEvent event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.accountId());
        Account account = locked.get(event.accountId());

        utils.apply(account, event.amount(), event.type());
        utils.checkBalances(locked);
        utils.saveAndRecordChange(account);

        // vai na mesma transação do saldo: ou o saldo e a confirmação são gravados juntos, ou nenhum dos dois
        outboxService.transactionConfirmed(event.transactionId());
    }

    /**
     * Corrige o saldo depois da alteração de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>O efeito antigo só é desfeito se a transação estava paga, porque a pendente nunca mexeu no saldo</li>
     *     <li>O valor novo só é aplicado se a transação ficou paga</li>
     *     <li>A conta pode ter mudado, então o antigo sai da conta antiga e o novo entra na conta nova</li>
     * </ul>
     *
     * @param event aviso com os dados de antes e de depois da transação
     */
    @Transactional
    public void updateBalanceFromUpdatedTransaction(TransactionUpdatedEvent event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.oldAccountId(), event.newAccountId());
        Account oldAccount = locked.get(event.oldAccountId());
        Account newAccount = locked.get(event.newAccountId());

        if (StatusTransactionEnum.PAID.equals(event.oldStatus())) {
            utils.revert(oldAccount, event.oldAmount(), event.oldType());
            utils.saveAndRecordChange(oldAccount);
        }

        if (StatusTransactionEnum.PAID.equals(event.newStatus())) {
            utils.apply(newAccount, event.newAmount(), event.newType());
            utils.saveAndRecordChange(newAccount);
        }

        utils.checkBalances(locked);
    }

    /**
     * Desfaz no saldo uma transação excluída.
     *
     * <p>Regras:
     * <ul>
     *     <li>A receita excluída sai do saldo e a despesa excluída volta para ele</li>
     * </ul>
     *
     * @param event aviso da transação excluída
     */
    @Transactional
    public void updateBalanceFromDeletedTransaction(TransactionDeletedAndRestoreEvent event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.accountId());
        Account account = locked.get(event.accountId());

        utils.revert(account, event.amount(), event.type());
        utils.checkBalances(locked);
        utils.saveAndRecordChange(account);
    }

    /**
     * Aplica de novo no saldo uma transação restaurada.
     *
     * <p>Regras:
     * <ul>
     *     <li>A transação restaurada volta a ter o mesmo efeito de quando foi criada</li>
     * </ul>
     *
     * @param event aviso da transação restaurada
     */
    @Transactional
    public void updateBalanceFromRestoreTransaction(TransactionDeletedAndRestoreEvent event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.accountId());
        Account account = locked.get(event.accountId());

        utils.apply(account, event.amount(), event.type());
        utils.checkBalances(locked);
        utils.saveAndRecordChange(account);
    }

    /**
     * Aplica nos saldos uma transferência criada.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor sai da conta de origem e entra na conta de destino</li>
     *     <li>Depois de mover, o transaction é avisado de que os saldos mudaram, para marcar a transferência como paga</li>
     * </ul>
     *
     * @param event aviso da transferência criada
     */
    @Transactional
    public void updateBalanceFromTransfer(TransferCreatedEventDTO event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.sourceAccountId(), event.destinationAccountId());
        Account sourceAccount = locked.get(event.sourceAccountId());
        Account destinationAccount = locked.get(event.destinationAccountId());

        utils.moveBetween(sourceAccount, destinationAccount, event.amount());
        utils.checkBalances(locked);
        utils.saveAll(sourceAccount, destinationAccount);

        // vai na mesma transação dos saldos: ou a movimentação e a confirmação são gravadas juntas, ou nenhuma
        outboxService.transferConfirmed(event.transferId());
    }

    /**
     * Corrige os saldos depois da alteração de uma transferência.
     *
     * <p>Regras:
     * <ul>
     *     <li>A transferência antiga é desfeita levando o valor do destino antigo de volta para a origem antiga</li>
     *     <li>Depois a nova é aplicada, e ela pode ter outras contas e outro valor</li>
     * </ul>
     *
     * @param event aviso com os dados de antes e de depois da transferência
     */
    @Transactional
    public void updateBalanceFromUpdatedTransfer(TransferUpdatedEventDTO event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(
                event.oldSourceAccountId(), event.oldDestinationAccountId(),
                event.newSourceAccountId(), event.newDestinationAccountId());

        Account oldSource = locked.get(event.oldSourceAccountId());
        Account oldDestination = locked.get(event.oldDestinationAccountId());

        Account newSource = locked.get(event.newSourceAccountId());
        Account newDestination = locked.get(event.newDestinationAccountId());

        utils.moveBetween(oldDestination, oldSource, event.oldAmount());
        utils.moveBetween(newSource, newDestination, event.newAmount());
        utils.checkBalances(locked);
        utils.saveAll(oldSource, oldDestination, newSource, newDestination);
    }

    /**
     * Desfaz nos saldos uma transferência excluída.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor sai da conta de destino e volta para a conta de origem</li>
     * </ul>
     *
     * @param event aviso da transferência excluída
     */
    @Transactional
    public void updateBalanceFromDeletedTransfer(TransferDeletedAndRestoreEventDTO event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.sourceAccountId(), event.destinationAccountId());
        Account sourceAccount = locked.get(event.sourceAccountId());
        Account destinationAccount = locked.get(event.destinationAccountId());

        utils.moveBetween(destinationAccount, sourceAccount, event.amount());
        utils.checkBalances(locked);
        utils.saveAll(sourceAccount, destinationAccount);
    }

    /**
     * Aplica de novo nos saldos uma transferência restaurada.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor sai outra vez da conta de origem e entra na conta de destino</li>
     * </ul>
     *
     * @param event aviso da transferência restaurada
     */
    @Transactional
    public void updateBalanceFromRestoreTransfer(TransferDeletedAndRestoreEventDTO event) {
        if (utils.alreadyProcessed(event.eventId())) {
            return;
        }

        LockedAccountsDto locked = utils.lock(event.sourceAccountId(), event.destinationAccountId());
        Account sourceAccount = locked.get(event.sourceAccountId());
        Account destinationAccount = locked.get(event.destinationAccountId());

        utils.moveBetween(sourceAccount, destinationAccount, event.amount());
        utils.checkBalances(locked);
        utils.saveAll(sourceAccount, destinationAccount);
    }
}
