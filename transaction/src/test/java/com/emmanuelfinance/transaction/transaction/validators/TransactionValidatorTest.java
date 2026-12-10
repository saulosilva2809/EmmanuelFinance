package com.emmanuelfinance.transaction.transaction.validators;

import com.emmanuelfinance.config.exceptions.APIException;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.category.CategoryClientCacheService;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClient;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClientCacheService;
import com.emmanuelfinance.shared.modules.creditcard.dto.CreditCardInternalSummaryDTO;
import com.emmanuelfinance.shared.modules.creditcard.exceptions.CreditCardNotFound;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidator;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidatorUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TransactionValidatorTest {

    @Mock
    private AccountOwnershipValidator accountOwnershipValidator;

    @Mock
    private CategoryClientCacheService categoryClientCacheService;

    @Mock
    private CreditCardClientCacheService creditCardClientCacheService;

    @Mock
    private AccountClient accountClient;

    @Mock
    private CreditCardClient creditCardClient;

    private TransactionValidator validator;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();
    private final UUID creditCardId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // o utils é o de verdade, para o teste cobrir as regras junto com a ordem das chamadas
        validator = new TransactionValidator(new TransactionValidatorUtils(
                accountOwnershipValidator, categoryClientCacheService, creditCardClientCacheService,
                accountClient, creditCardClient
        ));

        // por padrão a conta tem saldo suficiente; os testes de saldo sobrescrevem este stub
        stubBalance(accountId, "1000.00");
    }

    private void stubBalance(UUID id, String balance) {
        lenient().when(accountClient.getAccountSummaryInternal(id)).thenReturn(
                TransactionTestDataBuilder.accountSummaryInternalDTO(id, new BigDecimal(balance))
        );
    }

    private void assertDomainError(TransactionErrorCode expected, Executable executable) {
        APIException exception = assertThrows(TransactionDomainException.class, executable);
        assertEquals(expected.getStatus(), exception.getStatus());
        assertEquals(expected.getMessage(), exception.getMessage());
    }

    private void stubCategory(TypeTransactionEnum type) {
        when(categoryClientCacheService.getCategoryInternalSummaryDTO(categoryId))
                .thenReturn(TransactionTestDataBuilder.categoryInternalSummaryDTO(categoryId, type));
    }

    private void stubCard(UUID cardAccountId, String availableLimit) {
        CreditCardInternalSummaryDTO card = TransactionTestDataBuilder.creditCardInternalSummaryDTO(
                creditCardId, cardAccountId, new BigDecimal(availableLimit)
        );
        // o limite vem direto do cartão, e a conta do cartão vem do cache
        lenient().when(creditCardClient.getCreditCardInternalSummary(creditCardId)).thenReturn(card);
        lenient().when(creditCardClientCacheService.getCreditCardInternalSummaryDTO(creditCardId)).thenReturn(card);
    }

    @Nested
    @DisplayName("Cenários do create.validate")
    class CreateTests {

        @Test
        @DisplayName("Deve passar para despesa de conta válida")
        void shouldPassForValidAccountExpense() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);

            assertDoesNotThrow(() -> validator.create.validate(dto));

            verify(accountOwnershipValidator, times(1)).validate(accountId);
        }

        @Test
        @DisplayName("Deve passar para compra no cartão válida")
        void shouldPassForValidCardPurchase() {
            stubCard(accountId, "1000.00");
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 3);

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando o valor for negativo")
        void shouldThrowWhenAmountIsNegative() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, new BigDecimal("-1.00"), 1, false, null, TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.VALUE_LESS_THAN_OR_EQUAL_TO_ZERO, () -> validator.create.validate(dto));
            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve lançar erro quando o valor for 0")
        void shouldThrowWhenAmountIsZero() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, new BigDecimal("0"), 1, false, null, TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.VALUE_LESS_THAN_OR_EQUAL_TO_ZERO, () -> validator.create.validate(dto));
            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Não deve permitir agendar uma compra no cartão")
        void shouldRefuseAScheduledCardPurchase() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, creditCardId, BigDecimal.TEN, 1, true,
                    LocalDateTime.now().plusDays(1), TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.CARD_TRANSACTION_CANNOT_BE_SCHEDULED,
                    () -> validator.create.validate(dto));
            verifyNoInteractions(creditCardClient);
        }

        @Test
        @DisplayName("Deve lançar erro ao parcelar uma transação sem cartão")
        void shouldThrowWhenInstallmentsWithoutCard() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, BigDecimal.TEN, 3, false, null, TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.INSTALLMENTS_IN_TRANSACTION_ACCOUNT, () -> validator.create.validate(dto));
            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve lançar erro quando a compra no cartão não for despesa")
        void shouldThrowWhenCardTransactionIsIncome() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, creditCardId, BigDecimal.TEN, 1, false, null, TypeTransactionEnum.INCOME
            );

            assertDomainError(TransactionErrorCode.CARD_TRANSACTION_TYPE, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando o valor ultrapassar o limite disponível do cartão")
        void shouldThrowWhenAmountExceedsCardLimit() {
            stubCard(accountId, "50.00");
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 1);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_LIMIT_ON_THE_CARD, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve aceitar valor igual ao limite disponível do cartão")
        void shouldAcceptAmountEqualToCardLimit() {
            stubCard(accountId, "100.00");
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 1);

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando o número de parcelas for menor que 1")
        void shouldThrowWhenInstallmentsLessThanOne() {
            stubCard(accountId, "1000.00");
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 0);

            assertDomainError(TransactionErrorCode.NUMBER_OF_INSTALLMENTS, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar CreditCardNotFound quando o cartão pertencer a outra conta")
        void shouldThrowWhenCardBelongsToAnotherAccount() {
            stubCard(UUID.randomUUID(), "1000.00");
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 1);

            assertThrows(CreditCardNotFound.class, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando o tipo da categoria for incompatível com o da transação")
        void shouldThrowWhenCategoryTypeIsIncompatible() {
            stubCategory(TypeTransactionEnum.INCOME);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);

            assertDomainError(TransactionErrorCode.INCOMPATIBLE_CATEGORY_TYPE, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando a transação agendada não tiver data")
        void shouldThrowWhenScheduledWithoutDate() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, BigDecimal.TEN, 1, true, null, TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.SCHEDULED_TRANSACTION_DATE_REQUIRED, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando a data agendada estiver no passado")
        void shouldThrowWhenScheduledInThePast() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.scheduledDTO(
                    accountId, categoryId, LocalDateTime.now().minusDays(1)
            );

            assertDomainError(TransactionErrorCode.TRANSACTION_SCHEDULED_IN_THE_PAST, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve aceitar transação agendada para o futuro")
        void shouldAcceptScheduledInTheFuture() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.scheduledDTO(
                    accountId, categoryId, LocalDateTime.now().plusDays(1)
            );

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando a transação não agendada tiver data futura")
        void shouldThrowWhenUnscheduledHasAFutureDate() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, BigDecimal.TEN, 1, false, LocalDateTime.now().plusDays(1), TypeTransactionEnum.EXPENSE
            );

            assertDomainError(TransactionErrorCode.UNSCHEDULED_TRANSACTION_DATE_IN_THE_FUTURE, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve aceitar uma data passada em transação não agendada")
        void shouldAcceptAPastDateWhenUnscheduled() {
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, BigDecimal.TEN, 1, false, LocalDateTime.now().minusDays(3), TypeTransactionEnum.EXPENSE
            );

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }
    }

    @Nested
    @DisplayName("Cenários da validação de saldo")
    class BalanceTests {

        @Test
        @DisplayName("Deve lançar erro quando a despesa for maior que o saldo da conta")
        void shouldThrowWhenExpenseExceedsBalance() {
            stubBalance(accountId, "50.00");
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE, () -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Deve aceitar despesa igual ao saldo da conta")
        void shouldAcceptExpenseEqualToBalance() {
            stubBalance(accountId, "100.00");
            stubCategory(TypeTransactionEnum.EXPENSE);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Não deve validar saldo para receita")
        void shouldNotValidateBalanceForIncome() {
            stubBalance(accountId, "0.00");
            stubCategory(TypeTransactionEnum.INCOME);
            CreateTransactionDTO dto = TransactionTestDataBuilder.incomeDTO(accountId, categoryId);

            assertDoesNotThrow(() -> validator.create.validate(dto));
        }

        @Test
        @DisplayName("Não deve validar o saldo da conta para compra no cartão")
        void shouldNotValidateBalanceForCardPurchase() {
            stubCard(accountId, "1000.00");
            stubCategory(TypeTransactionEnum.EXPENSE);
            stubBalance(accountId, "0.00");
            CreateTransactionDTO dto = TransactionTestDataBuilder.cardDTO(accountId, categoryId, creditCardId, 1);

            assertDoesNotThrow(() -> validator.create.validate(dto));

            verify(accountClient, never()).getAccountSummaryInternal(accountId);
        }

        @Test
        @DisplayName("Deve validar a posse da conta antes de consultar o saldo")
        void shouldValidateOwnershipBeforeBalance() {
            doThrow(new com.emmanuelfinance.shared.modules.account.exceptions.AccountNotFound())
                    .when(accountOwnershipValidator).validate(accountId);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);

            assertThrows(com.emmanuelfinance.shared.modules.account.exceptions.AccountNotFound.class,
                    () -> validator.create.validate(dto));

            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Na atualização, deve lançar erro quando o novo valor for maior que o saldo")
        void shouldThrowOnUpdateWhenNewAmountExceedsBalance() {
            stubBalance(accountId, "50.00");
            Transaction existing = TransactionTestDataBuilder.transactionEntity(userId);
            existing.setAccountId(accountId);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, new BigDecimal("500.00"), null, null
            );

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE, () -> validator.update.validate(existing, dto));
        }

        @Test
        @DisplayName("Na atualização, deve consultar o saldo da nova conta quando a conta mudar")
        void shouldUseNewAccountBalanceOnUpdate() {
            UUID newAccountId = UUID.randomUUID();
            stubBalance(newAccountId, "10.00");
            Transaction existing = TransactionTestDataBuilder.transactionEntity(userId);
            existing.setAccountId(accountId);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    newAccountId, null, null, new BigDecimal("80.00"), null, null
            );

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE, () -> validator.update.validate(existing, dto));
        }

        @Test
        @DisplayName("Na atualização, não deve validar saldo quando o valor não for informado")
        void shouldNotValidateBalanceOnPartialUpdate() {
            Transaction existing = TransactionTestDataBuilder.transactionEntity(userId);
            // sem saldo: se ele fosse conferido, a alteração seria recusada
            stubBalance(existing.getAccountId(), "0.00");
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null
            );

            assertDoesNotThrow(() -> validator.update.validate(existing, dto));

            // a única pergunta ao account é se a conta foi excluída
            verify(accountClient, only()).getAccountSummaryInternal(existing.getAccountId());
        }
    }

    @Nested
    @DisplayName("Cenários do update.validate")
    class UpdateTests {

        private Transaction existing(boolean scheduled) {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            transaction.setAccountId(accountId);
            transaction.setScheduled(scheduled);
            transaction.setType(TypeTransactionEnum.EXPENSE);
            return transaction;
        }

        @ParameterizedTest(name = "novo valor {0}")
        @ValueSource(strings = {"0", "0.00", "-1.00"})
        @DisplayName("Deve recusar alterar o valor para zero ou negativo")
        void shouldRefuseANewAmountThatIsNotPositive(String amount) {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, new BigDecimal(amount), null, null);

            assertDomainError(TransactionErrorCode.VALUE_LESS_THAN_OR_EQUAL_TO_ZERO,
                    () -> validator.update.validate(existing(false), dto));
        }

        @Test
        @DisplayName("Deve aceitar alterar o valor para um centavo")
        void shouldAcceptANewAmountOfOneCent() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, new BigDecimal("0.01"), null, null);

            assertDoesNotThrow(() -> validator.update.validate(existing(false), dto));
        }

        @Test
        @DisplayName("Deve passar quando nenhum campo for informado")
        void shouldPassWhenNothingIsInformed() {
            assertDoesNotThrow(() -> validator.update.validate(existing(false), TransactionTestDataBuilder.emptyUpdateDTO()));

            verifyNoInteractions(accountOwnershipValidator, categoryClientCacheService);
        }

        @Test
        @DisplayName("Deve validar a posse da conta quando a conta for alterada")
        void shouldValidateAccountWhenChanged() {
            UUID newAccountId = UUID.randomUUID();
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(newAccountId, null, null, null, null, null);

            stubBalance(newAccountId, "1000.00");

            validator.update.validate(existing(false), dto);

            verify(accountOwnershipValidator, times(1)).validate(newAccountId);
        }

        @Test
        @DisplayName("Não deve validar a posse da conta quando for a mesma conta")
        void shouldNotValidateAccountWhenUnchanged() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(accountId, null, null, null, null, null);

            validator.update.validate(existing(false), dto);

            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve validar a categoria com o tipo atual da transação")
        void shouldValidateCategoryAgainstExistingType() {
            stubCategory(TypeTransactionEnum.INCOME);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(null, categoryId, null, null, null, null);

            assertDomainError(TransactionErrorCode.INCOMPATIBLE_CATEGORY_TYPE,
                    () -> validator.update.validate(existing(false), dto));
        }

        @Test
        @DisplayName("Deve validar a categoria com o novo tipo quando o tipo for alterado")
        void shouldValidateCategoryAgainstNewType() {
            stubCategory(TypeTransactionEnum.INCOME);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, categoryId, null, null, null, TypeTransactionEnum.INCOME
            );

            assertDoesNotThrow(() -> validator.update.validate(existing(false), dto));
        }

        @Test
        @DisplayName("Deve lançar erro ao informar data em uma transação que não é agendada")
        void shouldThrowWhenUnscheduledReceivesADate() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, null, LocalDateTime.now().plusDays(1), null
            );

            assertDomainError(TransactionErrorCode.UNSCHEDULED_TRANSACTION_DATE_NOT_ALLOWED,
                    () -> validator.update.validate(existing(false), dto));
        }

        // o mapper ignora campos nulos, então sem data nova a transação mantém a data que já tinha
        @Test
        @DisplayName("Deve alterar uma transação agendada sem exigir uma data nova")
        void shouldNotRequireADateToUpdateAScheduledTransaction() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null
            );

            assertDoesNotThrow(() -> validator.update.validate(existing(true), dto));
        }

        @Test
        @DisplayName("Deve aceitar uma nova data futura em uma transação agendada")
        void shouldAcceptANewFutureDate() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, null, LocalDateTime.now().plusDays(3), null
            );

            assertDoesNotThrow(() -> validator.update.validate(existing(true), dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando a nova data agendada estiver no passado")
        void shouldThrowWhenNewDateIsInThePast() {
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, null, LocalDateTime.now().minusDays(1), null
            );

            assertDomainError(TransactionErrorCode.TRANSACTION_SCHEDULED_IN_THE_PAST,
                    () -> validator.update.validate(existing(true), dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando modificar uma transação FAILED")
        void shouldRefuseUpdatingAFailedTransaction() {
            Transaction transaction = existing(false);
            transaction.setStatus(StatusTransactionEnum.FAILED);

            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null
            );

            assertDomainError(TransactionErrorCode.FAILED_TRANSACTION_CANNOT_BE_CHANGED,
                    () -> validator.update.validate(transaction, dto));
        }

        @Test
        @DisplayName("Deve lançar erro quando modificar uma transação que ainda está PROCESSING")
        void shouldRefuseUpdatingAProcessingTransaction() {
            Transaction transaction = existing(false);
            transaction.setStatus(StatusTransactionEnum.PROCESSING);

            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null
            );

            assertDomainError(TransactionErrorCode.TRANSACTION_STILL_PROCESSING,
                    () -> validator.update.validate(transaction, dto));
        }

        @Test
        @DisplayName("Deve permitir modificar uma transação já confirmada (PAID)")
        void shouldAllowUpdatingAPaidTransaction() {
            Transaction transaction = existing(false);
            transaction.setStatus(StatusTransactionEnum.PAID);

            assertDoesNotThrow(() -> validator.update.validate(transaction, TransactionTestDataBuilder.emptyUpdateDTO()));
        }
    }

    @Nested
    @DisplayName("Cenários do pay.validate")
    class PayTests {

        private Transaction pending(String amount) {
            Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                    userId, LocalDateTime.now().plusDays(1));
            transaction.setAccountId(accountId);
            transaction.setAmount(new BigDecimal(amount));
            transaction.setType(TypeTransactionEnum.EXPENSE);
            return transaction;
        }

        @Test
        @DisplayName("Deve permitir pagar uma despesa pendente igual ao saldo")
        void shouldAcceptAPendingExpenseWithBalance() {
            stubBalance(accountId, "100.00");

            assertDoesNotThrow(() -> validator.pay.validate(pending("100.00")));
        }

        @Test
        @DisplayName("Deve recusar o pagamento de uma despesa sem saldo")
        void shouldRefuseAnExpenseWithoutBalance() {
            stubBalance(accountId, "99.99");

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE,
                    () -> validator.pay.validate(pending("100.00")));
        }

        @Test
        @DisplayName("Deve permitir antecipar uma receita mesmo sem saldo")
        void shouldAcceptAPendingIncome() {
            stubBalance(accountId, "0.00");
            Transaction income = pending("100.00");
            income.setType(TypeTransactionEnum.INCOME);

            assertDoesNotThrow(() -> validator.pay.validate(income));
        }

        @Test
        @DisplayName("Não deve permitir pagar uma transação já paga")
        void shouldRefuseAPaidTransaction() {
            Transaction paid = pending("10.00");
            paid.setStatus(StatusTransactionEnum.PAID);

            assertDomainError(TransactionErrorCode.INVALID_PAYMENT_TRANSACTION_STATUS,
                    () -> validator.pay.validate(paid));
            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Não deve permitir pagar uma transação que falhou")
        void shouldRefuseAFailedTransaction() {
            Transaction failed = pending("10.00");
            failed.setStatus(StatusTransactionEnum.FAILED);

            assertDomainError(TransactionErrorCode.INVALID_PAYMENT_TRANSACTION_STATUS,
                    () -> validator.pay.validate(failed));
            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Compra no cartão agendada antes da proibição deve conferir o limite, e não o saldo")
        void shouldCheckTheCardLimitForAnOldScheduledPurchase() {
            stubCard(accountId, "50.00");
            Transaction purchase = pending("100.00");
            purchase.setCreditCardId(creditCardId);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_LIMIT_ON_THE_CARD,
                    () -> validator.pay.validate(purchase));
            // a única pergunta ao account é se a conta foi excluída, e não o saldo
            verify(accountClient, only()).getAccountSummaryInternal(accountId);
        }
    }

    @Nested
    @DisplayName("Cenários do restore.validate")
    class RestoreTests {

        @Test
        @DisplayName("Deve lançar erro quando a transação não estiver excluída")
        void shouldThrowWhenNotDeleted() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId, false);

            assertDomainError(TransactionErrorCode.RESTORE_TRANSACTION_NOT_DELETED,
                    () -> validator.restore.validate(transaction));
        }

        @Test
        @DisplayName("Deve passar para transação de conta excluída sem consultar o cartão")
        void shouldPassForDeletedAccountTransaction() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId, true);

            // a despesa volta a sair da conta, então precisa haver saldo
            stubBalance(transaction.getAccountId(), "1000.00");

            assertDoesNotThrow(() -> validator.restore.validate(transaction));

            verifyNoInteractions(creditCardClientCacheService);
        }

        @Test
        @DisplayName("Deve lançar erro quando o limite do cartão for insuficiente para restaurar")
        void shouldThrowWhenCardLimitIsInsufficient() {
            stubCard(accountId, "10.00");
            Transaction transaction = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, creditCardId);
            transaction.setDeleted(true);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_LIMIT_ON_THE_CARD,
                    () -> validator.restore.validate(transaction));
        }

        @Test
        @DisplayName("Deve passar quando o limite do cartão for suficiente")
        void shouldPassWhenCardLimitIsEnough() {
            stubCard(accountId, "1000.00");
            Transaction transaction = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, creditCardId);
            transaction.setDeleted(true);
            transaction.setStatus(StatusTransactionEnum.PAID);

            assertDoesNotThrow(() -> validator.restore.validate(transaction));
        }
    }

    @Nested
    @DisplayName("Cenários do saldo na alteração e na restauração")
    class DifferenceBalanceTests {

        private Transaction paidExpense(String amount) {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            transaction.setAccountId(accountId);
            transaction.setAmount(new BigDecimal(amount));
            return transaction;
        }

        private UpdateTransactionDTO newAmount(String amount) {
            return TransactionTestDataBuilder.updateDTO(
                    null, null, null, new BigDecimal(amount), null, null);
        }

        @Test
        @DisplayName("Alterar uma despesa paga exige saldo só para a diferença")
        void shouldRequireOnlyTheDifference() {
            stubBalance(accountId, "10.00");

            assertDoesNotThrow(() -> validator.update.validate(paidExpense("100.00"), newAmount("110.00")));
            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE,
                    () -> validator.update.validate(paidExpense("100.00"), newAmount("110.01")));
        }

        @Test
        @DisplayName("Transformar receita em despesa exige saldo sem a receita")
        void shouldCheckTheBalanceWhenOnlyTheTypeChanges() {
            stubBalance(accountId, "150.00");
            Transaction income = paidExpense("100.00");
            income.setType(TypeTransactionEnum.INCOME);
            lenient().when(categoryClientCacheService.getCategoryInternalSummaryDTO(any())).thenReturn(null);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, null, null, TypeTransactionEnum.EXPENSE);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE,
                    () -> validator.update.validate(income, dto));
        }

        @Test
        @DisplayName("Restaurar uma despesa de conta exige saldo")
        void shouldCheckTheBalanceOnRestore() {
            stubBalance(accountId, "10.00");
            Transaction transaction = paidExpense("100.00");
            transaction.setDeleted(true);

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE,
                    () -> validator.restore.validate(transaction));
        }
    }

    @Nested
    @DisplayName("Cenários do delete.validate")
    class DeleteTests {

        @Test
        @DisplayName("Não deve permitir excluir nem restaurar um pagamento de fatura")
        void shouldBlockInvoicePayments() {
            Transaction payment = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, creditCardId);
            payment.setCategoryId(null);

            assertDomainError(TransactionErrorCode.INVOICE_PAYMENT_CANNOT_BE_CHANGED,
                    () -> validator.delete.validate(payment));
            payment.setDeleted(true);
            assertDomainError(TransactionErrorCode.INVOICE_PAYMENT_CANNOT_BE_CHANGED,
                    () -> validator.restore.validate(payment));
        }

        @Test
        @DisplayName("Deve permitir excluir uma compra que ainda não foi paga")
        void shouldAllowAnUnpaidPurchase() {
            Transaction purchase = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, creditCardId);

            assertDoesNotThrow(() -> validator.delete.validate(purchase));

            verify(creditCardClient).isPurchaseAlreadyPaid(purchase.getId());
        }

        @Test
        @DisplayName("Não deve permitir excluir uma transação que ainda está PROCESSING")
        void shouldRefuseDeletingAProcessingTransaction() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            transaction.setStatus(StatusTransactionEnum.PROCESSING);

            assertDomainError(TransactionErrorCode.TRANSACTION_STILL_PROCESSING,
                    () -> validator.delete.validate(transaction));

            // a regra vem antes das consultas a outros serviços
            verifyNoInteractions(creditCardClient);
        }

        @Test
        @DisplayName("Deve permitir excluir uma transação já confirmada (PAID)")
        void shouldAllowDeletingAPaidTransaction() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            transaction.setStatus(StatusTransactionEnum.PAID);
            stubBalance(transaction.getAccountId(), "1000.00");

            assertDoesNotThrow(() -> validator.delete.validate(transaction));
        }
    }

    @Nested
    @DisplayName("Cenários de conta excluída")
    class DeletedAccountTests {

        private void stubDeletedAccount(UUID id) {
            // substitui o stub padrão, que é de uma conta ativa
            lenient().when(accountClient.getAccountSummaryInternal(id))
                    .thenReturn(TransactionTestDataBuilder.deletedAccountSummaryInternalDTO(id));
        }

        private Transaction paidTransaction() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            transaction.setAccountId(accountId);
            return transaction;
        }

        private Transaction pendingTransaction(TypeTransactionEnum type) {
            Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                    userId, LocalDateTime.now().plusDays(1));
            transaction.setAccountId(accountId);
            transaction.setType(type);
            return transaction;
        }

        @Test
        @DisplayName("Deve recusar alterar só a descrição de uma transação de conta excluída")
        void shouldRefuseAPartialUpdate() {
            stubDeletedAccount(accountId);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.update.validate(paidTransaction(), dto));
        }

        @Test
        @DisplayName("Deve recusar tirar a transação de uma conta excluída para uma conta ativa")
        void shouldRefuseMovingATransactionOutOfADeletedAccount() {
            stubDeletedAccount(accountId);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    UUID.randomUUID(), null, null, null, null, null);

            // a conta antiga também teria o saldo mudado, então a troca não pode ser uma saída
            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.update.validate(paidTransaction(), dto));
            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve recusar excluir uma transação de conta excluída")
        void shouldRefuseADeletion() {
            stubDeletedAccount(accountId);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.delete.validate(paidTransaction()));
        }

        @Test
        @DisplayName("Deve recusar excluir uma compra no cartão de conta excluída sem consultar o cartão")
        void shouldRefuseDeletingACardPurchase() {
            stubDeletedAccount(accountId);
            Transaction purchase = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, creditCardId);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.delete.validate(purchase));
            verifyNoInteractions(creditCardClient);
        }

        @Test
        @DisplayName("Deve recusar restaurar uma transação de conta excluída, mesmo com saldo")
        void shouldRefuseARestore() {
            stubDeletedAccount(accountId);
            Transaction transaction = paidTransaction();
            transaction.setDeleted(true);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.restore.validate(transaction));
        }

        @Test
        @DisplayName("Deve recusar pagar uma despesa agendada de conta excluída, mesmo com saldo")
        void shouldRefuseAPayment() {
            stubDeletedAccount(accountId);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.pay.validate(pendingTransaction(TypeTransactionEnum.EXPENSE)));
        }

        @Test
        @DisplayName("Deve recusar antecipar uma receita em conta excluída")
        void shouldRefuseReceivingAnIncome() {
            stubDeletedAccount(accountId);

            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION,
                    () -> validator.pay.validate(pendingTransaction(TypeTransactionEnum.INCOME)));
        }
    }
}
