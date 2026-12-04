package com.emmanuelfinance.account.services;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferDeletedAndRestoreEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferUpdatedEventDTO;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.account.Account;
import com.emmanuelfinance.account.AccountRepository;
import com.emmanuelfinance.account.AccountSelector;
import com.emmanuelfinance.account.AccountTestDataBuilder;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionUpdatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.emmanuelfinance.account.outbox.OutboxService;
import com.emmanuelfinance.account.exceptions.AccountDomainException;
import com.emmanuelfinance.account.exceptions.AccountErrorCode;
import com.emmanuelfinance.account.utils.AccountBalanceUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Slf4j
@ExtendWith(MockitoExtension.class)
public class AccountBalanceServiceTest {

    private AccountBalanceService accountBalanceService;

    @Mock
    private AccountSelector accountSelector;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private ProcessedEventService processedEventService;

    @Mock
    private OutboxService outboxService;

    private Account account;
    private UUID userId;

    @BeforeEach
    void setUp() {
        // o utils é o de verdade, para o teste cobrir a conta do saldo junto com o service
        accountBalanceService = new AccountBalanceService(new AccountBalanceUtils(
                accountSelector, accountRepository, outboxService, processedEventService), outboxService);

        userId = UUID.randomUUID();

        account = AccountTestDataBuilder.accountEntity(AccountTestDataBuilder.createAccountDTO(), userId, false);
    }

    private TransactionCreatedEvent createdEvent(
            UUID accountId,
            BigDecimal amount,
            TypeTransactionEnum type
    ) {
        return new TransactionCreatedEvent(
                UUID.randomUUID(),
                accountId,
                null,
                userId,
                amount,
                1,
                type,
                StatusTransactionEnum.PAID,
                LocalDateTime.now(), UUID.randomUUID()
        );
    }

    private TransactionUpdatedEvent updatedEvent(
            UUID oldAccountId,
            UUID newAccountId,
            BigDecimal oldAmount,
            BigDecimal newAmount,
            TypeTransactionEnum oldType,
            TypeTransactionEnum newType
    ) {
        return new TransactionUpdatedEvent(
                UUID.randomUUID(),
                oldAccountId,
                newAccountId,
                userId,
                oldAmount,
                newAmount,
                oldType,
                newType,
                StatusTransactionEnum.PAID,
                StatusTransactionEnum.PAID, UUID.randomUUID()
        );
    }

    private TransactionDeletedAndRestoreEvent deletedAndRestoreEvent(
            UUID accountId,
            BigDecimal amount,
            TypeTransactionEnum type
    ) {
        return new TransactionDeletedAndRestoreEvent(
                UUID.randomUUID(),
                accountId,
                null,
                userId,
                amount,
                1,
                type,
                StatusTransactionEnum.PAID,
                LocalDateTime.now(), UUID.randomUUID()
        );
    }

    @Nested
    @DisplayName("Tests of updateBalanceFromTransaction method")
    class UpdateBalanceFromTransaction {

        @Test
        @DisplayName("Deve adicionar no saldo da conta")
        void shouldAddToAccountBalance() {
            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionCreatedEvent event = createdEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromTransaction(event);
            assertEquals(new BigDecimal(6000), account.getCurrentBalance());
            log.info("Saldo esperado: 6000 - Saldo presente na conta: {}", account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
            verify(outboxService, times(1)).accountBalanceChanged(account);
        }

        @Test
        @DisplayName("Deve retirar no saldo da conta")
        void shouldSubtractFromAccountBalance() {
            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionCreatedEvent event = createdEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromTransaction(event);
            assertEquals(new BigDecimal(4000), account.getCurrentBalance());
            log.info("Saldo esperado: 4000 - Saldo presente na conta: {}", account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve confirmar a transação depois de aplicar o saldo")
        void shouldConfirmTheTransactionAfterApplyingTheBalance() {
            when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
            TransactionCreatedEvent event = createdEvent(
                    account.getId(), new BigDecimal(1000), TypeTransactionEnum.EXPENSE);

            accountBalanceService.updateBalanceFromTransaction(event);

            verify(outboxService).transactionConfirmed(event.transactionId());
        }

        @Test
        @DisplayName("Não deve confirmar quando o saldo não for suficiente")
        void shouldNotConfirmWhenTheBalanceIsNotEnough() {
            when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
            TransactionCreatedEvent event = createdEvent(
                    account.getId(), new BigDecimal(6000), TypeTransactionEnum.EXPENSE);

            assertThrows(AccountDomainException.class, () -> accountBalanceService.updateBalanceFromTransaction(event));

            verify(outboxService, never()).transactionConfirmed(any());
        }

        @Test
        @DisplayName("Não deve confirmar de novo um aviso que já foi tratado")
        void shouldNotConfirmARepeatedEvent() {
            when(processedEventService.alreadyProcessed(any())).thenReturn(true);
            TransactionCreatedEvent event = createdEvent(
                    account.getId(), new BigDecimal(1000), TypeTransactionEnum.EXPENSE);

            accountBalanceService.updateBalanceFromTransaction(event);

            verify(outboxService, never()).transactionConfirmed(any());
        }
    }

    @Nested
    @DisplayName("Tests of updateBalanceFromUpdatedTransaction method")
    class UpdateBalanceFromUpdatedTransaction {

        @Test
        @DisplayName("Deve alterar a conta da transação quando for receita")
        void shouldChangeTheTransactionAccountWhenItsIncome() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().add(new BigDecimal(1000)));

            Account newAccount = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(),
                    userId,
                    false
            );

            when(accountSelector.getAccountByIdWithLock(account.getId())).
                    thenReturn(account);

            when(accountSelector.getAccountByIdWithLock(newAccount.getId())).
                    thenReturn(newAccount);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    newAccount.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(1000),
                    TypeTransactionEnum.INCOME,
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta antiga: 5000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );
            log.info(
                    "Saldo esparado na conta nova: 6000. Saldo real na conta nova: {}",
                    newAccount.getCurrentBalance()
            );

            assertEquals(new BigDecimal(5000), account.getCurrentBalance());
            assertEquals(new BigDecimal(6000), newAccount.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar a conta da transação quando for despesa")
        void shouldChangeTheTransactionAccountWhenItsExpense() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().subtract(new BigDecimal(1000)));

            Account newAccount = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(),
                    userId,
                    false
            );

            when(accountSelector.getAccountByIdWithLock(account.getId())).
                    thenReturn(account);

            when(accountSelector.getAccountByIdWithLock(newAccount.getId())).
                    thenReturn(newAccount);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    newAccount.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(1000),
                    TypeTransactionEnum.EXPENSE,
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta antiga: 5000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );
            log.info(
                    "Saldo esparado na conta nova: 4000. Saldo real na conta nova: {}",
                    newAccount.getCurrentBalance()
            );

            assertEquals(new BigDecimal(5000), account.getCurrentBalance());
            assertEquals(new BigDecimal(4000), newAccount.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar o saldo da conta quando for receita")
        void shouldChangeTheBalanceInTheAccountWhenItIsIncome() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().add(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    account.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(2000),
                    TypeTransactionEnum.INCOME,
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta: 7000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );

            assertEquals(new BigDecimal(7000), account.getCurrentBalance());

            verify(accountRepository, times(2)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar o saldo da conta quando for despesa")
        void shouldChangeTheBalanceInTheAccountWhenItIsAnExpense() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().subtract(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    account.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(2000),
                    TypeTransactionEnum.EXPENSE,
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta: 3000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );

            assertEquals(new BigDecimal(3000), account.getCurrentBalance());

            verify(accountRepository, times(2)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar o saldo da conta quando altera o tipo de receita para despesa")
        void shouldChangeAccountBalanceWhenIncomeBecomesExpense() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().add(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    account.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(1000),
                    TypeTransactionEnum.INCOME,
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta: 4000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );

            assertEquals(new BigDecimal(4000), account.getCurrentBalance());

            verify(accountRepository, times(2)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar o saldo da conta quando altera o tipo de despesa para receita")
        void shouldChangeTheAccountBalanceWhenAnExpenseBecomesIncome() {
            // simulando uma transação
            account.setCurrentBalance(account.getCurrentBalance().subtract(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    account.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(1000),
                    TypeTransactionEnum.EXPENSE,
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esparado na conta: 6000. Saldo real na conta antiga: {}",
                    account.getCurrentBalance()
            );

            assertEquals(new BigDecimal(6000), account.getCurrentBalance());

            verify(accountRepository, times(2)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve alterar a conta e o saldo após mudar os dados da transação")
        void shouldChangeTheAccountAndBalanceWhenTransactionDataChanges() {
            account.setCurrentBalance(account.getCurrentBalance().add(new BigDecimal(1000)));

            Account newAccount = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(),
                    userId,
                    false
            );

            when(accountSelector.getAccountByIdWithLock(account.getId())).
                    thenReturn(account);

            when(accountSelector.getAccountByIdWithLock(newAccount.getId())).
                    thenReturn(newAccount);

            TransactionUpdatedEvent event = updatedEvent(
                    account.getId(),
                    newAccount.getId(),
                    new BigDecimal(1000),
                    new BigDecimal(1500),
                    TypeTransactionEnum.INCOME,
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromUpdatedTransaction(event);

            log.info(
                    "Saldo esperado na conta antiga: 5000. Saldo atual na conta antiga: {}",
                    account.getCurrentBalance()
            );

            log.info(
                    "Saldo esperado na conta nova: 3500. Saldo atual na conta antiga: {}",
                    newAccount.getCurrentBalance()
            );

            assertEquals(new BigDecimal(5000), account.getCurrentBalance());
            assertEquals(new BigDecimal(3500), newAccount.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
            verify(accountRepository, times(1)).saveAndFlush(newAccount);
        }
    }

    @Nested
    @DisplayName("Tests of updateBalanceFromDeletedTransaction method")
    class UpdateBalanceFromDeletedTransaction {

        @Test
        @DisplayName("Deve diminuir o saldo da conta quando deletar uma transação do tipo receita")
        void shouldDecreaseAccountBalanceWhenDeletingAnIncomeTransaction() {
            // simulando transação de 1000
            account.setCurrentBalance(account.getCurrentBalance().add(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionDeletedAndRestoreEvent event = deletedAndRestoreEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromDeletedTransaction(event);
            log.info("Saldo esperado na conta: 5000. Saldo atual na conta: {}", account.getCurrentBalance());

            assertEquals(new BigDecimal(5000), account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve aumentar o saldo da conta quando deletar uma transação do tipo despesa")
        void shouldIncreaseAccountBalanceWhenDeletingAnIncomeTransaction() {
            // simulando transação de 1000
            account.setCurrentBalance(account.getCurrentBalance().subtract(new BigDecimal(1000)));

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionDeletedAndRestoreEvent event = deletedAndRestoreEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromDeletedTransaction(event);
            log.info("Saldo esperado na conta: 5000. Saldo atual na conta: {}", account.getCurrentBalance());

            assertEquals(new BigDecimal(5000), account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }
    }

    @Nested
    @DisplayName("Tests of updateBalanceFromRestoreTransaction method")
    class UpdateBalanceFromRestoreTransaction {

        @Test
        @DisplayName("Deve aumentar o saldo da conta quando restaurar uma transação do tipo receita")
        void shouldIncreaseAccountBalanceWhenRestoringAnIncomeTransaction() {
            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionDeletedAndRestoreEvent event = deletedAndRestoreEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.INCOME
            );

            accountBalanceService.updateBalanceFromRestoreTransaction(event);
            log.info("Saldo esperado na conta: 6000. Saldo atual na conta: {}", account.getCurrentBalance());

            assertEquals(new BigDecimal(6000), account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }

        @Test
        @DisplayName("Deve diminuir o saldo da conta quando restaurar uma transação do tipo despesa")
        void shouldIncreaseAccountBalanceWhenRestoringAnExpenseTransaction() {
            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);

            TransactionDeletedAndRestoreEvent event = deletedAndRestoreEvent(
                    account.getId(),
                    new BigDecimal(1000),
                    TypeTransactionEnum.EXPENSE
            );

            accountBalanceService.updateBalanceFromRestoreTransaction(event);
            log.info("Saldo esperado na conta: 4000. Saldo atual na conta: {}", account.getCurrentBalance());

            assertEquals(new BigDecimal(4000), account.getCurrentBalance());

            verify(accountRepository, times(1)).saveAndFlush(account);
        }
    }

    @Nested
    @DisplayName("Tests of updateBalanceFromTransfer method")
    class UpdateBalanceFromTransfer {

        @Test
        @DisplayName("Deve tirar o valor da conta de origem e somar na conta de destino")
        void shouldMoveTheAmountBetweenTheAccounts() {
            Account destination = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(),
                    userId,
                    false
            );

            when(accountSelector.getAccountByIdWithLock(account.getId()))
                    .thenReturn(account);
            when(accountSelector.getAccountByIdWithLock(destination.getId()))
                    .thenReturn(destination);

            accountBalanceService.updateBalanceFromTransfer(
                    new TransferCreatedEventDTO(UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(1000), UUID.randomUUID())
            );

            assertEquals(new BigDecimal(4000), account.getCurrentBalance());
            assertEquals(new BigDecimal(6000), destination.getCurrentBalance());

            verify(accountRepository).saveAndFlush(account);
            verify(accountRepository).saveAndFlush(destination);
            verify(outboxService).accountBalanceChanged(account);
            verify(outboxService).accountBalanceChanged(destination);
        }

        @Test
        @DisplayName("Deve confirmar a transferência depois de mover o valor")
        void shouldConfirmTheTransferAfterMovingTheAmount() {
            Account destination = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(), userId, false);
            when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
            when(accountSelector.getAccountByIdWithLock(destination.getId())).thenReturn(destination);
            TransferCreatedEventDTO event = new TransferCreatedEventDTO(
                    UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(1000), UUID.randomUUID());

            accountBalanceService.updateBalanceFromTransfer(event);

            verify(outboxService).transferConfirmed(event.transferId());
        }

        @Test
        @DisplayName("Não deve confirmar a transferência quando a origem não tiver saldo")
        void shouldNotConfirmTheTransferWhenTheBalanceIsNotEnough() {
            Account destination = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(), userId, false);
            when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
            when(accountSelector.getAccountByIdWithLock(destination.getId())).thenReturn(destination);
            TransferCreatedEventDTO event = new TransferCreatedEventDTO(
                    UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(6000), UUID.randomUUID());

            assertThrows(AccountDomainException.class, () -> accountBalanceService.updateBalanceFromTransfer(event));

            verify(outboxService, never()).transferConfirmed(any());
        }

        @Test
        @DisplayName("Não deve confirmar de novo uma transferência que já foi tratada")
        void shouldNotConfirmARepeatedTransfer() {
            TransferCreatedEventDTO event = new TransferCreatedEventDTO(
                    UUID.randomUUID(), account.getId(), UUID.randomUUID(), BigDecimal.TEN, UUID.randomUUID());
            when(processedEventService.alreadyProcessed(event.eventId())).thenReturn(true);

            accountBalanceService.updateBalanceFromTransfer(event);

            verifyNoInteractions(accountSelector, accountRepository, outboxService);
        }
    }

    @Test
    @DisplayName("Não deve mexer no saldo quando o aviso já foi processado")
    void shouldIgnoreARepeatedEvent() {
        TransactionCreatedEvent event = createdEvent(account.getId(), BigDecimal.TEN, TypeTransactionEnum.EXPENSE);
        when(processedEventService.alreadyProcessed(event.eventId())).thenReturn(true);

        accountBalanceService.updateBalanceFromTransaction(event);

        verifyNoInteractions(accountSelector, accountRepository, outboxService);
    }

    @Test
    @DisplayName("Deve desfazer a transferência antiga e aplicar a nova")
    void shouldMoveTheDifferenceWhenTheTransferIsUpdated() {
        Account destination = AccountTestDataBuilder.accountEntity(
                AccountTestDataBuilder.createAccountDTO(), userId, false);
        when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
        when(accountSelector.getAccountByIdWithLock(destination.getId())).thenReturn(destination);

        accountBalanceService.updateBalanceFromUpdatedTransfer(new TransferUpdatedEventDTO(
                UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(1000),
                account.getId(), destination.getId(), new BigDecimal(1500), UUID.randomUUID()));

        assertEquals(new BigDecimal(4500), account.getCurrentBalance());
        assertEquals(new BigDecimal(5500), destination.getCurrentBalance());
        verify(accountRepository, times(1)).saveAndFlush(account);
        verify(accountRepository, times(1)).saveAndFlush(destination);
        // só a criação espera confirmação
        verify(outboxService, never()).transferConfirmed(any());
    }

    @Test
    @DisplayName("Deve devolver o dinheiro quando a transferência for excluída e tirar de novo na restauração")
    void shouldRevertAndReapplyTheTransfer() {
        Account destination = AccountTestDataBuilder.accountEntity(
                AccountTestDataBuilder.createAccountDTO(), userId, false);
        when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
        when(accountSelector.getAccountByIdWithLock(destination.getId())).thenReturn(destination);
        TransferDeletedAndRestoreEventDTO event = new TransferDeletedAndRestoreEventDTO(
                UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(1000), UUID.randomUUID());

        accountBalanceService.updateBalanceFromDeletedTransfer(event);

        assertEquals(new BigDecimal(6000), account.getCurrentBalance());
        assertEquals(new BigDecimal(4000), destination.getCurrentBalance());

        accountBalanceService.updateBalanceFromRestoreTransfer(event);

        assertEquals(new BigDecimal(5000), account.getCurrentBalance());
        assertEquals(new BigDecimal(5000), destination.getCurrentBalance());
    }

    @Nested
    @DisplayName("Cenários de saldo insuficiente")
    class NotEnoughBalance {

        @BeforeEach
        void stubAccount() {
            lenient().when(accountSelector.getAccountByIdWithLock(account.getId())).thenReturn(account);
        }

        private Account otherAccount() {
            Account other = AccountTestDataBuilder.accountEntity(
                    AccountTestDataBuilder.createAccountDTO(), userId, false);
            when(accountSelector.getAccountByIdWithLock(other.getId())).thenReturn(other);
            return other;
        }

        private void assertRefused(org.junit.jupiter.api.function.Executable executable) {
            AccountDomainException exception = assertThrows(AccountDomainException.class, executable);
            assertEquals(AccountErrorCode.NOT_ENOUGH_BALANCE, exception.getErrorCode());
        }

        @Test
        @DisplayName("Deve recusar a despesa maior que o saldo sem salvar nada")
        void shouldRefuseAnExpenseAboveTheBalance() {
            assertRefused(() -> accountBalanceService.updateBalanceFromTransaction(
                    createdEvent(account.getId(), new BigDecimal(5001), TypeTransactionEnum.EXPENSE)));

            verifyNoInteractions(accountRepository, outboxService);
        }

        @Test
        @DisplayName("Deve aceitar a despesa que zera a conta")
        void shouldAcceptAnExpenseEqualToTheBalance() {
            accountBalanceService.updateBalanceFromTransaction(
                    createdEvent(account.getId(), new BigDecimal(5000), TypeTransactionEnum.EXPENSE));

            assertEquals(BigDecimal.ZERO, account.getCurrentBalance());
        }

        @Test
        @DisplayName("Deve aceitar a receita maior que o saldo")
        void shouldAcceptAnIncomeAboveTheBalance() {
            accountBalanceService.updateBalanceFromTransaction(
                    createdEvent(account.getId(), new BigDecimal(9000), TypeTransactionEnum.INCOME));

            assertEquals(new BigDecimal(14000), account.getCurrentBalance());
        }

        @Test
        @DisplayName("Deve aceitar receita em uma conta que continua negativa")
        void shouldAcceptMoneyIntoANegativeAccount() {
            account.setCurrentBalance(new BigDecimal(-100));

            accountBalanceService.updateBalanceFromTransaction(
                    createdEvent(account.getId(), new BigDecimal(40), TypeTransactionEnum.INCOME));

            assertEquals(new BigDecimal(-60), account.getCurrentBalance());
        }

        @Test
        @DisplayName("Deve recusar a exclusão de uma receita que já foi gasta")
        void shouldRefuseTheDeletionOfASpentIncome() {
            assertRefused(() -> accountBalanceService.updateBalanceFromDeletedTransaction(
                    deletedAndRestoreEvent(account.getId(), new BigDecimal(6000), TypeTransactionEnum.INCOME)));
        }

        @Test
        @DisplayName("Deve recusar a restauração de uma despesa sem saldo")
        void shouldRefuseTheRestoreOfAnExpense() {
            assertRefused(() -> accountBalanceService.updateBalanceFromRestoreTransaction(
                    deletedAndRestoreEvent(account.getId(), new BigDecimal(6000), TypeTransactionEnum.EXPENSE)));
        }

        @Test
        @DisplayName("Deve recusar a alteração que aumenta a despesa além do saldo")
        void shouldRefuseAnUpdateAboveTheBalance() {
            assertRefused(() -> accountBalanceService.updateBalanceFromUpdatedTransaction(updatedEvent(
                    account.getId(), account.getId(), new BigDecimal(1000), new BigDecimal(7000),
                    TypeTransactionEnum.EXPENSE, TypeTransactionEnum.EXPENSE)));
        }

        @Test
        @DisplayName("Deve olhar só o resultado, mesmo que o saldo fique negativo no meio da alteração")
        void shouldLookOnlyAtTheFinalBalance() {
            account.setCurrentBalance(new BigDecimal(100));

            accountBalanceService.updateBalanceFromUpdatedTransaction(updatedEvent(
                    account.getId(), account.getId(), new BigDecimal(1000), new BigDecimal(1500),
                    TypeTransactionEnum.INCOME, TypeTransactionEnum.INCOME));

            assertEquals(new BigDecimal(600), account.getCurrentBalance());
        }

        @Test
        @DisplayName("Deve recusar a transferência sem saldo na origem")
        void shouldRefuseATransferAboveTheBalance() {
            Account destination = otherAccount();

            assertRefused(() -> accountBalanceService.updateBalanceFromTransfer(new TransferCreatedEventDTO(
                    UUID.randomUUID(), account.getId(), destination.getId(), new BigDecimal(5001), UUID.randomUUID())));

            verifyNoInteractions(accountRepository, outboxService);
        }

        @Test
        @DisplayName("Deve recusar a exclusão de transferência quando o destino já gastou o valor")
        void shouldRefuseTheDeletionOfASpentTransfer() {
            Account destination = otherAccount();
            destination.setCurrentBalance(new BigDecimal(10));

            assertRefused(() -> accountBalanceService.updateBalanceFromDeletedTransfer(
                    new TransferDeletedAndRestoreEventDTO(UUID.randomUUID(), account.getId(), destination.getId(),
                            new BigDecimal(1000), UUID.randomUUID())));
        }
    }
}
