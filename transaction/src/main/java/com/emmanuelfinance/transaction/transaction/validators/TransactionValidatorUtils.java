package com.emmanuelfinance.transaction.transaction.validators;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
import com.emmanuelfinance.shared.modules.account.exceptions.AccountNotFound;
import com.emmanuelfinance.shared.modules.category.CategoryClientCacheService;
import com.emmanuelfinance.shared.modules.category.dtos.CategoryInternalSummaryDTO;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClient;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClientCacheService;
import com.emmanuelfinance.shared.modules.creditcard.dto.CreditCardInternalSummaryDTO;
import com.emmanuelfinance.shared.modules.creditcard.exceptions.CreditCardNotFound;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TransactionValidatorUtils {

    private final AccountOwnershipValidator accountOwnershipValidator;
    private final CategoryClientCacheService categoryClientCacheService;
    private final CreditCardClientCacheService creditCardClientCacheService;
    private final AccountClient accountClient;
    private final CreditCardClient creditCardClient;

    // ---------------------------------------------------------------- transação (geral)

    /**
     * Verifica o status da transaction antes de alterar.
     *
     * <p>Regras:
     * <ul>
     *     <li>Transações com o status FAILED não podem ser alteradas</li>
     * </ul>
     *
     * @param transaction a transação a ser verificada
     *
     * @throws TransactionDomainException caso o status seja FAILED
     */
    public void checkStatusBeforeChanging(Transaction transaction) {
        if (transaction.getStatus() == StatusTransactionEnum.FAILED) {
            throw new TransactionDomainException(TransactionErrorCode.FAILED_TRANSACTION_CANNOT_BE_CHANGED);
        }
    }

    /**
     * Verifica se a conta ou o cartão já terminou de aplicar a transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>Uma transação PROCESSING ainda não teve o valor confirmado pela conta ou pelo cartão</li>
     *     <li>Alterar ou excluir nesse momento desfaria um valor que talvez nunca tenha sido aplicado</li>
     * </ul>
     *
     * @param transaction a transação a ser verificada
     *
     * @throws TransactionDomainException caso o status seja PROCESSING
     */
    public void checkIfIsNotProcessing(Transaction transaction) {
        if (transaction.getStatus() == StatusTransactionEnum.PROCESSING) {
            throw new TransactionDomainException(TransactionErrorCode.TRANSACTION_STILL_PROCESSING);
        }
    }

    // ---------------------------------------------------------------- valor e parcelas

    /**
     * Valida se o valor da transação é maior que zero.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor deve ser maior que zero: zero e negativo são recusados</li>
     * </ul>
     *
     * @param amount valor da transação
     *
     * @throws TransactionDomainException caso o valor seja zero ou negativo
     */
    public void validateNegativeValue(BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new TransactionDomainException(TransactionErrorCode.VALUE_LESS_THAN_OR_EQUAL_TO_ZERO);
        }
    }

    /**
     * Valida o novo valor informado em uma alteração.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor só é conferido quando é informado e é diferente do atual</li>
     *     <li>O novo valor deve ser maior que zero</li>
     * </ul>
     *
     * @param existing transação já cadastrada
     * @param data dados da alteração
     *
     * @throws TransactionDomainException caso o novo valor seja zero ou negativo
     */
    public void validateNewAmount(Transaction existing, UpdateTransactionDTO data) {
        if (data.amount() != null && data.amount().compareTo(existing.getAmount()) != 0) {
            validateNegativeValue(data.amount());
        }
    }

    /**
     * Valida se uma transação sem cartão não está sendo parcelada.
     *
     * <p>Regras:
     * <ul>
     *     <li>Só compras no cartão de crédito podem ter mais de uma parcela</li>
     * </ul>
     *
     * @param creditCardId id do cartão de crédito, nulo quando a transação é na conta
     * @param installmentsCount número de parcelas
     *
     * @throws TransactionDomainException caso uma transação sem cartão seja parcelada
     */
    public void validateInstallmentsWithoutCard(UUID creditCardId, Integer installmentsCount) {
        if (creditCardId == null && installmentsCount != null && installmentsCount > 1) {
            throw new TransactionDomainException(TransactionErrorCode.INSTALLMENTS_IN_TRANSACTION_ACCOUNT);
        }
    }

    /**
     * Valida o número mínimo de parcelas.
     *
     * <p>Regras:
     * <ul>
     *     <li>Quando informado, o número de parcelas deve ser pelo menos 1, com ou sem cartão</li>
     * </ul>
     *
     * @param installmentsCount número de parcelas
     *
     * @throws TransactionDomainException caso o número de parcelas seja menor que 1
     */
    public void validateInstallmentsCount(Integer installmentsCount) {
        if (installmentsCount != null && installmentsCount < 1) {
            throw new TransactionDomainException(TransactionErrorCode.NUMBER_OF_INSTALLMENTS);
        }
    }

    // ---------------------------------------------------------------- conta

    /**
     * Valida se a conta da transação não foi excluída.
     *
     * <p>Regras:
     * <ul>
     *     <li>Uma transação de uma conta excluída não pode ser alterada, excluída, restaurada nem paga</li>
     *     <li>A conta excluída continua parada até a pessoa restaurá-la</li>
     *     <li>A pergunta vai direto ao account, sem cache, porque é ela que decide</li>
     * </ul>
     *
     * @param accountId id da conta em que a transação está
     *
     * @throws TransactionDomainException caso a conta esteja excluída
     */
    public void checkIfTheAccountIsNotDeleted(UUID accountId) {
        AccountSummaryInternalDTO accountSummary = accountClient.getAccountSummaryInternal(accountId);

        if (accountSummary.deleted()) {
            throw new TransactionDomainException(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION);
        }
    }

    /**
     * Valida se a conta pertence ao usuário logado.
     *
     * <p>Regras:
     * <ul>
     *     <li>O usuário só movimenta as próprias contas</li>
     * </ul>
     *
     * @param accountId id da conta
     *
     * @throws AccountNotFound caso a conta não seja do usuário
     */
    public void validateAccountOwnership(UUID accountId) {
        accountOwnershipValidator.validate(accountId);
    }

    /**
     * Valida o dono da nova conta em uma alteração.
     *
     * <p>Regras:
     * <ul>
     *     <li>A conta só é conferida quando é informada e é diferente da atual</li>
     *     <li>A nova conta deve pertencer ao usuário logado</li>
     * </ul>
     *
     * @param existing transação já cadastrada
     * @param data dados da alteração
     *
     * @throws AccountNotFound caso a nova conta não seja do usuário
     */
    public void validateNewAccountOwnership(Transaction existing, UpdateTransactionDTO data) {
        if (data.accountId() != null && !data.accountId().equals(existing.getAccountId())) {
            validateAccountOwnership(data.accountId());
        }
    }

    /**
     * Valida o saldo da conta na criação de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>Compras no cartão não olham o saldo, porque usam o limite do cartão</li>
     *     <li>Despesas na conta precisam de saldo suficiente</li>
     * </ul>
     *
     * @param data dados da nova transação
     *
     * @throws TransactionDomainException caso o saldo seja insuficiente
     */
    public void validateBalanceOnCreate(CreateTransactionDTO data) {
        if (data.creditCardId() == null) {
            validateAccountBalance(data.amount(), data.accountId(), data.type());
        }
    }

    /**
     * Valida o saldo da conta depois de uma alteração.
     *
     * <p>Regras:
     * <ul>
     *     <li>Só vale para despesas na conta em que o valor, a conta ou o tipo mudaram</li>
     *     <li>Na mesma conta, o efeito antigo de uma transação paga é desfeito antes da comparação</li>
     *     <li>O saldo resultante deve cobrir o novo valor</li>
     * </ul>
     *
     * @param existing transação já cadastrada
     * @param data dados da alteração
     *
     * @throws TransactionDomainException caso o saldo seja insuficiente
     */
    public void validateBalanceAfterUpdate(Transaction existing, UpdateTransactionDTO data) {
        UUID accountId = data.accountId() != null ? data.accountId() : existing.getAccountId();
        BigDecimal amount = data.amount() != null ? data.amount() : existing.getAmount();
        TypeTransactionEnum type = data.type() != null ? data.type() : existing.getType();

        boolean nothingChanged = accountId.equals(existing.getAccountId())
                && amount.compareTo(existing.getAmount()) == 0
                && type == existing.getType();
        if (existing.getCreditCardId() != null || nothingChanged || !TypeTransactionEnum.EXPENSE.equals(type)) {
            return;
        }

        BigDecimal available = accountClient.getAccountSummaryInternal(accountId).currentBalance();

        // só transação paga já mexeu no saldo: a despesa volta para a conta, e a receita sai dela
        if (StatusTransactionEnum.PAID.equals(existing.getStatus()) && accountId.equals(existing.getAccountId())) {
            available = TypeTransactionEnum.EXPENSE.equals(existing.getType())
                    ? available.add(existing.getAmount())
                    : available.subtract(existing.getAmount());
        }

        if (amount.compareTo(available) > 0) {
            throw new TransactionDomainException(TransactionErrorCode.INSUFFICIENT_BALANCE);
        }
    }

    /**
     * Valida se a conta tem saldo para uma despesa.
     *
     * <p>Regras:
     * <ul>
     *     <li>O valor de uma despesa não pode ser maior que o saldo atual</li>
     *     <li>Receitas não dependem de saldo</li>
     * </ul>
     *
     * @param amount valor da transação
     * @param accountId id da conta
     * @param type tipo da transação
     *
     * @throws TransactionDomainException caso o saldo seja insuficiente
     */
    private void validateAccountBalance(BigDecimal amount, UUID accountId, TypeTransactionEnum type) {
        // quem decide pergunta direto ao account, porque o saldo guardado em cache pode estar atrasado
        AccountSummaryInternalDTO accountSummary = accountClient.getAccountSummaryInternal(accountId);

        if (amount.compareTo(accountSummary.currentBalance()) > 0 && TypeTransactionEnum.EXPENSE.equals(type)) {
            throw new TransactionDomainException(TransactionErrorCode.INSUFFICIENT_BALANCE);
        }
    }

    // ---------------------------------------------------------------- cartão de crédito

    /**
     * Valida o tipo de uma transação feita no cartão.
     *
     * <p>Regras:
     * <ul>
     *     <li>Compras no cartão de crédito só podem ser do tipo EXPENSE</li>
     * </ul>
     *
     * @param creditCardId id do cartão de crédito, nulo quando a transação é na conta
     * @param type tipo da transação
     *
     * @throws TransactionDomainException caso a transação no cartão não seja uma despesa
     */
    public void validateCardTransactionType(UUID creditCardId, TypeTransactionEnum type) {
        if (creditCardId != null && !TypeTransactionEnum.EXPENSE.equals(type)) {
            throw new TransactionDomainException(TransactionErrorCode.CARD_TRANSACTION_TYPE);
        }
    }

    /**
     * Valida se o cartão de crédito possui limite disponível.
     *
     * <p>Regras:
     * <ul>
     *     <li>Só vale para transações no cartão</li>
     *     <li>O limite disponível no cartão deve ser maior ou igual ao valor da transação</li>
     * </ul>
     *
     * @param creditCardId id do cartão de crédito, nulo quando a transação é na conta
     * @param amount valor da transação
     *
     * @throws TransactionDomainException caso o limite seja insuficiente
     */
    public void validateCreditCardLimit(UUID creditCardId, BigDecimal amount) {
        if (creditCardId == null) {
            return;
        }

        // o limite que decide a compra vem direto do cartão, sem cache
        CreditCardInternalSummaryDTO creditCard = creditCardClient.getCreditCardInternalSummary(creditCardId);

        if (amount.compareTo(creditCard.availableLimit()) > 0) {
            throw new TransactionDomainException(TransactionErrorCode.INSUFFICIENT_LIMIT_ON_THE_CARD);
        }
    }

    /**
     * Valida se o cartão de crédito é da mesma conta da transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>Só vale para transações no cartão</li>
     *     <li>A conta do cartão deve ser a mesma informada na transação</li>
     * </ul>
     *
     * @param accountId id da conta
     * @param creditCardId id do cartão de crédito, nulo quando a transação é na conta
     *
     * @throws CreditCardNotFound caso o cartão não exista ou seja de outra conta
     */
    public void validateCreditCardAccount(UUID accountId, UUID creditCardId) {
        if (creditCardId == null) {
            return;
        }

        CreditCardInternalSummaryDTO creditCard = creditCardClientCacheService.getCreditCardInternalSummaryDTO(creditCardId);

        if (creditCard == null || !creditCard.accountId().equals(accountId)) {
            throw new CreditCardNotFound();
        }
    }

    /**
     * Valida se uma compra no cartão ainda pode ser excluída.
     *
     * <p>Regras:
     * <ul>
     *     <li>Uma compra de fatura já paga não pode ser excluída</li>
     * </ul>
     *
     * @param transaction transação que será excluída
     *
     * @throws TransactionDomainException caso a compra já tenha sido paga
     */
    public void checkIfPurchaseIsNotPaid(Transaction transaction) {
        // apagar compra de fatura paga devolveria um limite que o pagamento já devolveu
        if (transaction.getCreditCardId() != null
                && creditCardClient.isPurchaseAlreadyPaid(transaction.getId())) {
            throw new TransactionDomainException(TransactionErrorCode.CARD_PURCHASE_ALREADY_PAID);
        }
    }

    /**
     * Valida se uma compra no cartão de crédito está sendo agendada.
     *
     * <p>Regras:
     * <ul>
     *     <li>Compras no cartão de crédito não podem ser agendadas</li>
     *     <li>Transações na conta podem ser agendadas</li>
     * </ul>
     *
     * @param creditCardId id do cartão de crédito, nulo quando a transação é na conta
     * @param scheduled indica se a transação será agendada
     *
     * @throws TransactionDomainException caso a transação seja no cartão e esteja agendada
     */
    public void validateScheduledCardPurchase(UUID creditCardId, Boolean scheduled) {
        if (creditCardId != null && Boolean.TRUE.equals(scheduled)) {
            throw new TransactionDomainException(TransactionErrorCode.CARD_TRANSACTION_CANNOT_BE_SCHEDULED);
        }
    }

    // ---------------------------------------------------------------- categoria

    /**
     * Valida se o tipo da categoria é o mesmo tipo da transação.
     *
     * <p>Regras:
     * <ul>
     *    <li>Os tipos permitidos são EXPENSE e INCOME</li>
     *    <li>O tipo da categoria deve ser o mesmo da transação</li>
     * </ul>
     *
     * @param categoryId o id da categoria
     * @param transactionType o tipo da transação
     *
     * @throws TransactionDomainException caso os tipos sejam diferentes
     */
    public void checkCategoryAndTransactionType(UUID categoryId, TypeTransactionEnum transactionType) {
        CategoryInternalSummaryDTO categoryDTO = categoryClientCacheService.getCategoryInternalSummaryDTO(categoryId);

        if (categoryDTO.type() != transactionType) {
            throw new TransactionDomainException(TransactionErrorCode.INCOMPATIBLE_CATEGORY_TYPE);
        }
    }

    /**
     * Valida a nova categoria informada em uma alteração.
     *
     * <p>Regras:
     * <ul>
     *     <li>A categoria só é conferida quando é informada</li>
     *     <li>Ela é comparada com o novo tipo ou, se ele não vier, com o tipo atual</li>
     * </ul>
     *
     * @param existing transação já cadastrada
     * @param data dados da alteração
     *
     * @throws TransactionDomainException caso os tipos sejam diferentes
     */
    public void validateNewCategory(Transaction existing, UpdateTransactionDTO data) {
        if (data.categoryId() != null) {
            TypeTransactionEnum targetType = data.type() != null ? data.type() : existing.getType();
            checkCategoryAndTransactionType(data.categoryId(), targetType);
        }
    }

    // ---------------------------------------------------------------- agendamento

    /**
     * Valida as regras de data para transações agendadas e não agendadas.
     *
     * <p>Regras:
     * <ul>
     *     <li>Transações agendadas devem possuir uma data de execução.</li>
     *     <li>A data de agendamento não pode estar no passado.</li>
     *     <li>Transações não agendadas podem informar uma data passada, nunca futura.</li>
     * </ul>
     *
     * @param scheduled indica se a transação será agendada
     * @param date data prevista para execução da transação
     *
     * @throws TransactionDomainException caso alguma regra de agendamento seja violada
     */
    public void validateScheduledDate(Boolean scheduled, LocalDateTime date) {
        boolean isScheduled = Boolean.TRUE.equals(scheduled);
        boolean hasDate = date != null;

        if (isScheduled) {
            if (!hasDate) {
                throw new TransactionDomainException(TransactionErrorCode.SCHEDULED_TRANSACTION_DATE_REQUIRED);
            }

            // a folga de um minuto cobre o tempo entre o envio do pedido e a conferência
            if (date.isBefore(LocalDateTime.now().minusMinutes(1))) {
                throw new TransactionDomainException(TransactionErrorCode.TRANSACTION_SCHEDULED_IN_THE_PAST);
            }
        } else if (hasDate && date.isAfter(LocalDateTime.now().plusMinutes(1))) {
            // sem agendamento o valor vale na hora, então a data só pode ser de agora ou de antes
            throw new TransactionDomainException(TransactionErrorCode.UNSCHEDULED_TRANSACTION_DATE_IN_THE_FUTURE);
        }
    }

    /**
     * Valida a nova data informada na alteração de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>A data só é conferida quando é informada</li>
     *     <li>Só uma transação agendada pode receber uma nova data</li>
     *     <li>A nova data não pode estar no passado</li>
     * </ul>
     *
     * @param existing transação já cadastrada
     * @param data dados da alteração
     *
     * @throws TransactionDomainException caso a transação não seja agendada ou a data esteja no passado
     */
    public void validateNewScheduledDate(Transaction existing, UpdateTransactionDTO data) {
        if (data.date() == null) {
            return;
        }

        if (!existing.isScheduled()) {
            throw new TransactionDomainException(TransactionErrorCode.UNSCHEDULED_TRANSACTION_DATE_NOT_ALLOWED);
        }

        validateScheduledDate(true, data.date());
    }

    // ---------------------------------------------------------------- exclusão e restauração

    /**
     * Valida se a transação está excluída.
     *
     * <p>Regras:
     * <ul>
     *     <li>Só é possível restaurar uma transação excluída</li>
     * </ul>
     *
     * @param transaction transação que será restaurada
     *
     * @throws TransactionDomainException caso a transação não esteja excluída
     */
    public void checkIfTransactionIsDeleted(Transaction transaction) {
        if (!transaction.isDeleted()) {
            throw new TransactionDomainException(TransactionErrorCode.RESTORE_TRANSACTION_NOT_DELETED);
        }
    }

    /**
     * Valida se a transação não é um pagamento de fatura.
     *
     * <p>Regras:
     * <ul>
     *     <li>Pagamentos de fatura não podem ser excluídos nem restaurados</li>
     * </ul>
     *
     * @param transaction transação que será excluída ou restaurada
     *
     * @throws TransactionDomainException caso seja um pagamento de fatura
     */
    public void checkIfIsNotInvoicePayment(Transaction transaction) {
        // o pagamento de fatura é a única transação com cartão e sem categoria
        if (transaction.getCreditCardId() != null && transaction.getCategoryId() == null) {
            throw new TransactionDomainException(TransactionErrorCode.INVOICE_PAYMENT_CANNOT_BE_CHANGED);
        }
    }

    /**
     * Valida se há dinheiro ou limite para restaurar a transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>Compras no cartão precisam de limite disponível</li>
     *     <li>Despesas pagas na conta precisam de saldo</li>
     * </ul>
     *
     * @param transaction transação que será restaurada
     *
     * @throws TransactionDomainException caso o limite ou o saldo seja insuficiente
     */
    public void validateFundsOnRestore(Transaction transaction) {
        if (transaction.getCreditCardId() != null) {
            validateCreditCardLimit(transaction.getCreditCardId(), transaction.getAmount());
        } else if (StatusTransactionEnum.PAID.equals(transaction.getStatus())) {
            // a despesa paga volta a sair da conta quando é restaurada
            validateAccountBalance(transaction.getAmount(), transaction.getAccountId(), transaction.getType());
        }
    }

    // ---------------------------------------------------------------- pagamento (transações agendadas)

    /**
     * Valida se a transação está pendente para ser paga antes da data.
     *
     * <p>Regras:
     * <ul>
     *     <li>Apenas transações PENDING, ou seja, agendadas e ainda não executadas, podem ser pagas</li>
     * </ul>
     *
     * @param transaction transação que será paga
     *
     * @throws TransactionDomainException caso o status não seja PENDING
     */
    public void checkTransactionStatus(Transaction transaction) {
        if (transaction.getStatus() != StatusTransactionEnum.PENDING) {
            throw new TransactionDomainException(TransactionErrorCode.INVALID_PAYMENT_TRANSACTION_STATUS);
        }
    }

    /**
     * Valida se há dinheiro ou limite para pagar a transação agora.
     *
     * <p>Regras:
     * <ul>
     *     <li>Compras no cartão precisam de limite disponível</li>
     *     <li>Despesas na conta precisam de saldo</li>
     *     <li>Receitas não dependem de saldo</li>
     *     <li>A conferência do cartão atende compras que foram agendadas antes de o agendamento no cartão ser proibido</li>
     * </ul>
     *
     * @param transaction transação que será paga
     *
     * @throws TransactionDomainException caso o limite ou o saldo seja insuficiente
     */
    public void validateFundsOnPayment(Transaction transaction) {
        if (transaction.getCreditCardId() != null) {
            validateCreditCardLimit(transaction.getCreditCardId(), transaction.getAmount());
        } else {
            validateAccountBalance(transaction.getAmount(), transaction.getAccountId(), transaction.getType());
        }
    }
}
