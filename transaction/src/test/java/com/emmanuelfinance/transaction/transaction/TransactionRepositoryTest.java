package com.emmanuelfinance.transaction.transaction;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
public class TransactionRepositoryTest {

    @Autowired
    private TransactionRepository transactionRepository;

    @Test
    @DisplayName("existsByIdempotencyKey deve retornar true quando já existir uma transação com a chave")
    void shouldReturnTrueWhenKeyExists() {
        Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
        transaction.setIdempotencyKey("chave-existente");
        transactionRepository.saveAndFlush(transaction);

        assertTrue(transactionRepository.existsByIdempotencyKey("chave-existente"));
    }

    @Test
    @DisplayName("existsByIdempotencyKey deve retornar false quando a chave não existir")
    void shouldReturnFalseWhenKeyDoesNotExist() {
        assertFalse(transactionRepository.existsByIdempotencyKey("chave-inexistente"));
    }

    @Test
    @DisplayName("Deve persistir uma transação sem categoria (pagamento de fatura)")
    void shouldPersistTransactionWithoutCategory() {
        Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
        transaction.setCategoryId(null);

        Transaction saved = transactionRepository.saveAndFlush(transaction);

        assertNull(transactionRepository.findById(saved.getId()).orElseThrow().getCategoryId());
    }

    @Nested
    @DisplayName("Cenários do existsByCategoryIdAndUserId")
    class CategoryUsedTests {

        private final UUID userId = UUID.randomUUID();

        private Transaction saveWithCategory(UUID ownerId, UUID categoryId, boolean deleted) {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(ownerId, deleted);
            transaction.setCategoryId(categoryId);
            return transactionRepository.saveAndFlush(transaction);
        }

        @Test
        @DisplayName("Deve retornar true quando a pessoa tiver uma transação com a categoria")
        void shouldReturnTrueWhenCategoryIsUsed() {
            UUID categoryId = UUID.randomUUID();
            saveWithCategory(userId, categoryId, false);

            assertTrue(transactionRepository.existsByCategoryIdAndUserId(categoryId, userId));
        }

        @Test
        @DisplayName("Deve contar a transação excluída como uso da categoria")
        void shouldCountDeletedTransactions() {
            UUID categoryId = UUID.randomUUID();
            saveWithCategory(userId, categoryId, true);

            assertTrue(transactionRepository.existsByCategoryIdAndUserId(categoryId, userId));
        }

        @Test
        @DisplayName("Deve retornar false quando nenhuma transação usar a categoria")
        void shouldReturnFalseWhenCategoryIsNotUsed() {
            saveWithCategory(userId, UUID.randomUUID(), false);

            assertFalse(transactionRepository.existsByCategoryIdAndUserId(UUID.randomUUID(), userId));
        }

        @Test
        @DisplayName("Não deve considerar a transação de outra pessoa")
        void shouldIgnoreTransactionsOfAnotherUser() {
            UUID categoryId = UUID.randomUUID();
            saveWithCategory(UUID.randomUUID(), categoryId, false);

            assertFalse(transactionRepository.existsByCategoryIdAndUserId(categoryId, userId));
        }
    }

    @Nested
    @DisplayName("Cenários do findPendingScheduledByAccountIdForUpdate")
    class ScheduledByAccountTests {

        private final UUID accountId = UUID.randomUUID();

        private Transaction save(UUID account, StatusTransactionEnum status, boolean scheduled, boolean deleted) {
            return transactionRepository.saveAndFlush(TransactionTestDataBuilder.transactionEntity(
                    UUID.randomUUID(), account, UUID.randomUUID(), null, TransactionTestDataBuilder.DEFAULT_AMOUNT,
                    status, scheduled, LocalDateTime.now().plusDays(3), TypeTransactionEnum.EXPENSE, deleted
            ));
        }

        @Test
        @DisplayName("Deve trazer só as agendadas pendentes e não excluídas da conta")
        void shouldReturnOnlyThePendingScheduledTransactionsOfTheAccount() {
            Transaction scheduled = save(accountId, StatusTransactionEnum.PENDING, true, false);
            save(accountId, StatusTransactionEnum.PENDING, false, false);
            save(accountId, StatusTransactionEnum.PROCESSING, true, false);
            save(accountId, StatusTransactionEnum.PENDING, true, true);
            save(UUID.randomUUID(), StatusTransactionEnum.PENDING, true, false);

            List<Transaction> result = transactionRepository.findPendingScheduledByAccountIdForUpdate(accountId);

            assertEquals(List.of(scheduled.getId()), result.stream().map(Transaction::getId).toList());
        }
    }
}
