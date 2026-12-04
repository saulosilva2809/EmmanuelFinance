package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.shared.enums.BanksEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
import com.emmanuelfinance.shared.modules.account.exceptions.AccountNotFound;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.transaction.transfer.dtos.CreateTransferDTO;
import com.emmanuelfinance.transaction.transfer.dtos.UpdateTransferDTO;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferDomainException;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferValidatorService")
class TransferValidatorServiceTest {

    @Mock
    private AccountOwnershipValidator accountOwnershipValidator;

    @Mock
    private AccountClient accountClient;

    @InjectMocks
    private TransferValidatorService validator;

    // uma transferência paga de 100.00, usada como a "transferência que já existe"
    private final Transfer transfer = TransferTestDataBuilder.paidTransfer();

    private void stubBalance(UUID accountId, String balance) {
        when(accountClient.getAccountSummaryInternal(accountId)).thenReturn(new AccountSummaryInternalDTO(
                accountId, "Conta", BanksEnum.C6_BANK, new BigDecimal(balance), false));
    }

    // com saldo de sobra, para só a exclusão da conta explicar a recusa
    private void stubDeletedAccount(UUID accountId) {
        when(accountClient.getAccountSummaryInternal(accountId)).thenReturn(new AccountSummaryInternalDTO(
                accountId, "Conta", BanksEnum.C6_BANK, new BigDecimal("1000.00"), true));
    }

    // a origem é conferida primeiro: quando ela já está excluída, o destino nem é consultado
    private void stubOneDeletedAccount(boolean sourceDeleted) {
        if (sourceDeleted) {
            stubDeletedAccount(transfer.getSourceAccountId());
            return;
        }
        stubBalance(transfer.getSourceAccountId(), "1000.00");
        stubDeletedAccount(transfer.getDestinationAccountId());
    }

    private void assertDeletedAccount(Executable executable) {
        assertError(TransferErrorCode.DELETED_ACCOUNT_TRANSFER, executable);
    }

    private CreateTransferDTO create(UUID source, UUID destination, String amount) {
        return new CreateTransferDTO(source, destination, new BigDecimal(amount), null);
    }

    private UpdateTransferDTO newAmount(String amount) {
        return new UpdateTransferDTO(null, null, new BigDecimal(amount), null);
    }

    private void assertError(TransferErrorCode expected, Executable executable) {
        assertEquals(expected.getMessage(), assertThrows(TransferDomainException.class, executable).getMessage());
    }

    @Nested
    @DisplayName("Criar")
    class Create {

        @ParameterizedTest(name = "valor {0}")
        @ValueSource(strings = {"0", "-1"})
        @DisplayName("Deve recusar valor zero ou negativo sem consultar a conta")
        void shouldRefuseZeroAndNegativeAmounts(String amount) {
            assertError(TransferErrorCode.VALUE_MUST_BE_POSITIVE,
                    () -> validator.create.validate(create(UUID.randomUUID(), UUID.randomUUID(), amount)));

            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Deve recusar transferir para a mesma conta")
        void shouldRefuseTheSameAccount() {
            UUID account = UUID.randomUUID();

            assertError(TransferErrorCode.SAME_ACCOUNTS,
                    () -> validator.create.validate(create(account, account, "10")));
        }

        @Test
        @DisplayName("Deve conferir o dono da conta antes de olhar o saldo")
        void shouldCheckTheOwnershipBeforeTheBalance() {
            CreateTransferDTO data = create(UUID.randomUUID(), UUID.randomUUID(), "10");
            doThrow(new AccountNotFound()).when(accountOwnershipValidator).validate(data.sourceAccountId());

            assertThrows(AccountNotFound.class, () -> validator.create.validate(data));

            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Deve recusar quando o saldo da origem não cobre o valor")
        void shouldRefuseWhenTheBalanceIsNotEnough() {
            CreateTransferDTO data = create(UUID.randomUUID(), UUID.randomUUID(), "10.01");
            stubBalance(data.sourceAccountId(), "10.00");

            assertError(TransferErrorCode.INSUFFICIENT_BALANCE, () -> validator.create.validate(data));
        }
    }

    @Nested
    @DisplayName("Alterar")
    class Update {

        @Test
        @DisplayName("Deve exigir saldo só para a diferença do novo valor")
        void shouldNeedBalanceOnlyForTheDifferenceOnUpdate() {
            stubBalance(transfer.getSourceAccountId(), "10.00");
            stubBalance(transfer.getDestinationAccountId(), "0.00");

            // de 100 para 110 faltam 10, que é exatamente o saldo; com 110.01 falta um centavo
            assertDoesNotThrow(() -> validator.update.validate(transfer, newAmount("110.00")));
            assertError(TransferErrorCode.INSUFFICIENT_BALANCE,
                    () -> validator.update.validate(transfer, newAmount("110.01")));
        }

        @Test
        @DisplayName("Não deve consultar saldo nem dono quando só a descrição muda")
        void shouldNotAskTheBalanceWhenOnlyTheDescriptionChanges() {
            // sem saldo: se ele fosse conferido, a alteração seria recusada
            stubBalance(transfer.getSourceAccountId(), "0.00");
            stubBalance(transfer.getDestinationAccountId(), "0.00");

            validator.update.validate(transfer, new UpdateTransferDTO(null, null, null, "Outra"));

            // a única pergunta ao account é se cada conta foi excluída
            verify(accountClient).getAccountSummaryInternal(transfer.getSourceAccountId());
            verify(accountClient).getAccountSummaryInternal(transfer.getDestinationAccountId());
            verifyNoMoreInteractions(accountClient);
            verifyNoInteractions(accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve recusar alterar uma transferência que ainda está processando")
        void shouldRefuseChangingAProcessingTransfer() {
            transfer.setStatus(StatusTransactionEnum.PROCESSING);

            assertError(TransferErrorCode.TRANSFER_STILL_PROCESSING,
                    () -> validator.update.validate(transfer, newAmount("1")));

            verifyNoInteractions(accountClient, accountOwnershipValidator);
        }

        @Test
        @DisplayName("Deve recusar alterar uma transferência que falhou")
        void shouldRefuseChangingAFailedTransfer() {
            transfer.setStatus(StatusTransactionEnum.FAILED);
            stubBalance(transfer.getSourceAccountId(), "1000.00");
            stubBalance(transfer.getDestinationAccountId(), "1000.00");

            assertError(TransferErrorCode.FAILED_TRANSFER_CANNOT_BE_CHANGED,
                    () -> validator.update.validate(transfer, newAmount("1")));
        }
    }

    @Nested
    @DisplayName("Excluir")
    class Delete {

        @Test
        @DisplayName("Deve recusar excluir uma transferência que ainda está processando")
        void shouldRefuseDeletingAProcessingTransfer() {
            transfer.setStatus(StatusTransactionEnum.PROCESSING);

            assertError(TransferErrorCode.TRANSFER_STILL_PROCESSING, () -> validator.delete.validate(transfer));

            verifyNoInteractions(accountClient);
        }

        @Test
        @DisplayName("Deve exigir saldo na conta de destino para devolver o valor")
        void shouldNeedBalanceInTheDestinationToDelete() {
            stubBalance(transfer.getSourceAccountId(), "0.00");
            stubBalance(transfer.getDestinationAccountId(), "99.99");

            assertError(TransferErrorCode.INSUFFICIENT_BALANCE, () -> validator.delete.validate(transfer));
        }
    }

    @Nested
    @DisplayName("Restaurar")
    class Restore {

        @Test
        @DisplayName("Deve exigir saldo na conta de origem para refazer a transferência")
        void shouldNeedBalanceInTheSourceToRestore() {
            transfer.setDeleted(true);
            stubBalance(transfer.getSourceAccountId(), "99.99");
            stubBalance(transfer.getDestinationAccountId(), "0.00");

            assertError(TransferErrorCode.INSUFFICIENT_BALANCE, () -> validator.restore.validate(transfer));
        }
    }

    @Nested
    @DisplayName("Conta excluída")
    class DeletedAccount {

        @ParameterizedTest(name = "origem excluída: {0}")
        @ValueSource(booleans = {true, false})
        @DisplayName("Deve recusar alterar quando a origem ou o destino foi excluído")
        void shouldRefuseAnUpdate(boolean sourceDeleted) {
            stubOneDeletedAccount(sourceDeleted);

            assertDeletedAccount(() -> validator.update.validate(
                    transfer, new UpdateTransferDTO(null, null, null, "Outra")));
        }

        @ParameterizedTest(name = "origem excluída: {0}")
        @ValueSource(booleans = {true, false})
        @DisplayName("Deve recusar excluir quando a origem ou o destino foi excluído")
        void shouldRefuseADeletion(boolean sourceDeleted) {
            stubOneDeletedAccount(sourceDeleted);

            assertDeletedAccount(() -> validator.delete.validate(transfer));
        }

        @ParameterizedTest(name = "origem excluída: {0}")
        @ValueSource(booleans = {true, false})
        @DisplayName("Deve recusar restaurar quando a origem ou o destino foi excluído")
        void shouldRefuseARestore(boolean sourceDeleted) {
            transfer.setDeleted(true);
            stubOneDeletedAccount(sourceDeleted);

            assertDeletedAccount(() -> validator.restore.validate(transfer));
        }

        @Test
        @DisplayName("Deve avisar que a conta foi excluída, e não que falta saldo, ao restaurar")
        void shouldReportTheDeletedAccountBeforeTheBalance() {
            transfer.setDeleted(true);
            when(accountClient.getAccountSummaryInternal(transfer.getSourceAccountId())).thenReturn(
                    new AccountSummaryInternalDTO(transfer.getSourceAccountId(), "Conta", BanksEnum.C6_BANK,
                            BigDecimal.ZERO, true));

            assertDeletedAccount(() -> validator.restore.validate(transfer));
        }
    }
}
