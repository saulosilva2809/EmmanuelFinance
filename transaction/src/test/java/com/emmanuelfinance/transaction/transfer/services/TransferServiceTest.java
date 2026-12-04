package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.TransferRepository;
import com.emmanuelfinance.transaction.transfer.TransferSelector;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.shared.enums.BanksEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.dtos.IdempotencyDataDTO;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import com.emmanuelfinance.transaction.transaction.services.IdempotencyService;
import com.emmanuelfinance.transaction.transfer.dtos.CreateTransferDTO;
import com.emmanuelfinance.transaction.transfer.dtos.UpdateTransferDTO;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferDomainException;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferErrorCode;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferService")
class TransferServiceTest {

    private static final String IDEMPOTENCY_KEY = "chave";

    @Mock
    private TransferRepository transferRepository;

    @Mock
    private SecurityUtils securityUtils;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private TransferEventsService transferEventsService;

    @Mock
    private TransferSelector transferSelector;

    @Mock
    private TransferOutbox transferOutbox;

    @Mock
    private TransferMapper transferMapper;

    @Mock
    private AccountOwnershipValidator accountOwnershipValidator;

    @Mock
    private AccountClient accountClient;

    private TransferService transferService;

    @BeforeEach
    void setUp() {
        // as regras são testadas à parte; aqui o validator de verdade só precisa deixar passar ou barrar
        TransferValidatorService validator = new TransferValidatorService(accountOwnershipValidator, accountClient);
        transferService = new TransferService(transferRepository, securityUtils, validator, idempotencyService,
                transferMapper, transferEventsService, transferSelector, transferOutbox);
    }

    private void stubBalance(UUID accountId, String balance) {
        when(accountClient.getAccountSummaryInternal(accountId)).thenReturn(new AccountSummaryInternalDTO(
                accountId, "Conta", BanksEnum.C6_BANK, new BigDecimal(balance), false));
    }

    private CreateTransferDTO createData(String amount) {
        return new CreateTransferDTO(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(amount), "Reserva");
    }

    // o mapper de verdade monta a entidade; o resto do mapeamento não importa para estes testes
    private void mapToEntity(CreateTransferDTO data) {
        when(transferMapper.toEntity(data)).thenReturn(Mappers.getMapper(TransferMapper.class).toEntity(data));
    }

    @Nested
    @DisplayName("Criar")
    class Create {

        @Test
        @DisplayName("Deve gravar a transferência como processando e registrar os avisos do outbox")
        void shouldCreateAProcessingTransferAndRegisterTheOutboxEvents() {
            UUID userId = UUID.randomUUID();
            CreateTransferDTO data = createData("50.00");
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            stubBalance(data.sourceAccountId(), "100.00");
            when(idempotencyService.generateKey(any(IdempotencyDataDTO.class))).thenReturn(IDEMPOTENCY_KEY);
            when(transferRepository.save(any(Transfer.class))).thenAnswer(invocation -> invocation.getArgument(0));
            mapToEntity(data);

            transferService.create(data);

            verify(idempotencyService).validateAndLock(IDEMPOTENCY_KEY);
            verify(transferRepository).save(argThat(transfer -> transfer.getStatus() == StatusTransactionEnum.PROCESSING
                    && userId.equals(transfer.getUserId()) && IDEMPOTENCY_KEY.equals(transfer.getIdempotencyKey())));
            verify(transferOutbox).transferChanged(any(Transfer.class));
            verify(transferEventsService).publishCreatedIfProcessing(any(Transfer.class));
        }

        @Test
        @DisplayName("Não deve gravar nada quando a conta de origem não tem saldo")
        void shouldNotSaveWhenTheSourceHasNoBalance() {
            CreateTransferDTO data = createData("50.00");
            when(securityUtils.getCurrentUserId()).thenReturn(UUID.randomUUID());
            stubBalance(data.sourceAccountId(), "10.00");

            assertThrows(TransferDomainException.class, () -> transferService.create(data));

            verifyNoInteractions(transferRepository, transferOutbox, transferEventsService);
        }

        // EF-14: a chave de idempotência só trava por 2 minutos, depois disso o mesmo pedido é uma nova transferência
        @Nested
        @DisplayName("Transferência repetida (EF-14)")
        class RepeatedTransfer {

            @Test
            @DisplayName("Deve recusar dentro dos 2 minutos, com a trava ativa, sem gravar nada")
            void shouldRefuseAnIdenticalTransferInsideTheTwoMinutesWindow() {
                CreateTransferDTO data = createData("50.00");
                when(securityUtils.getCurrentUserId()).thenReturn(UUID.randomUUID());
                stubBalance(data.sourceAccountId(), "100.00");
                when(idempotencyService.generateKey(any(IdempotencyDataDTO.class))).thenReturn(IDEMPOTENCY_KEY);
                doThrow(new TransactionDomainException(TransactionErrorCode.TRANSACTION_ALREADY_EXISTS))
                        .when(idempotencyService).validateAndLock(IDEMPOTENCY_KEY);

                TransactionDomainException exception = assertThrows(TransactionDomainException.class,
                        () -> transferService.create(data));

                assertEquals(TransactionErrorCode.TRANSACTION_ALREADY_EXISTS.getMessage(), exception.getMessage());
                verifyNoInteractions(transferRepository, transferOutbox, transferEventsService);
            }

            @Test
            @DisplayName("Deve aceitar depois que a trava expira, mesmo com a mesma chave já gravada")
            void shouldAcceptAnIdenticalTransferAfterTheLockExpires() {
                CreateTransferDTO data = createData("50.00");
                when(securityUtils.getCurrentUserId()).thenReturn(UUID.randomUUID());
                stubBalance(data.sourceAccountId(), "100.00");
                when(idempotencyService.generateKey(any(IdempotencyDataDTO.class))).thenReturn(IDEMPOTENCY_KEY);
                when(transferRepository.save(any(Transfer.class))).thenAnswer(invocation -> invocation.getArgument(0));
                mapToEntity(data);

                // a trava não lança na segunda vez porque o redis já a apagou
                transferService.create(data);
                transferService.create(data);

                verify(idempotencyService, times(2)).validateAndLock(IDEMPOTENCY_KEY);
                verify(transferRepository, times(2)).save(argThat(transfer ->
                        IDEMPOTENCY_KEY.equals(transfer.getIdempotencyKey())));
                verify(transferEventsService, times(2)).publishCreatedIfProcessing(any(Transfer.class));
            }
        }
    }

    // EF-14: roda as migrations de verdade num h2 limpo, porque os outros testes deixam o hibernate criar a tabela
    // e por isso nunca enxergariam o índice único criado na V8
    @Nested
    @DisplayName("Migrations da chave de idempotência (EF-14)")
    class IdempotencyKeyMigration {

        private Connection connection;

        @BeforeEach
        void createEmptyDatabase() throws SQLException {
            // um banco por teste, para um não enxergar a tabela do outro
            connection = DriverManager.getConnection(
                    "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        }

        @AfterEach
        void closeDatabase() throws SQLException {
            connection.close();
        }

        private void migrate(String... files) {
            for (String file : files) {
                ScriptUtils.executeSqlScript(connection,
                        new EncodedResource(new ClassPathResource("db/migration/" + file), StandardCharsets.UTF_8));
            }
        }

        private void insertTransferWithTheSameKey() throws SQLException {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO transfer (id, user_id, idempotency_key, amount, created_at) "
                            + "VALUES (?, ?, ?, 50.00, CURRENT_TIMESTAMP)")) {
                insert.setObject(1, UUID.randomUUID());
                insert.setObject(2, UUID.randomUUID());
                insert.setString(3, IDEMPOTENCY_KEY);
                insert.executeUpdate();
            }
        }

        @Test
        @DisplayName("Só com a V8, deve recusar para sempre uma segunda transferência com a mesma chave")
        void shouldRefuseTheSameKeyTwiceBeforeTheFix() throws SQLException {
            migrate("V8__create_transfer_entity.sql");
            insertTransferWithTheSameKey();

            assertThrows(SQLException.class, this::insertTransferWithTheSameKey);
        }

        @Test
        @DisplayName("Com a V8 e a V11, deve aceitar uma transferência igual depois da janela de 2 minutos")
        void shouldAcceptTheSameKeyAfterTheFix() throws SQLException {
            migrate("V8__create_transfer_entity.sql", "V11__remove_uk_transfer_idempotency_key.sql");
            insertTransferWithTheSameKey();

            assertDoesNotThrow(this::insertTransferWithTheSameKey);
        }
    }

    @Nested
    @DisplayName("Alterar")
    class Update {

        @Test
        @DisplayName("Deve guardar os valores antigos no aviso de atualização")
        void shouldRegisterTheOldValuesWhenUpdating() {
            Transfer transfer = TransferTestDataBuilder.paidTransfer();
            UUID source = transfer.getSourceAccountId();
            UUID destination = transfer.getDestinationAccountId();
            UpdateTransferDTO data = new UpdateTransferDTO(null, null, new BigDecimal("150.00"), null);
            when(transferSelector.getTransferByUserIdAndIdForUpdate(transfer.getId())).thenReturn(transfer);
            stubBalance(source, "50.00");
            stubBalance(destination, "0.00");
            doAnswer(invocation -> {
                transfer.setAmount(data.amount());
                return null;
            }).when(transferMapper).updateEntityFromDTO(data, transfer);
            when(transferRepository.saveAndFlush(transfer)).thenReturn(transfer);

            transferService.update(transfer.getId(), data);

            verify(transferOutbox).transferChanged(transfer);
            verify(transferEventsService).publishUpdatedIfPaid(transfer, source, destination, new BigDecimal("100.00"));
        }
    }

    @Nested
    @DisplayName("Excluir")
    class Delete {

        @Test
        @DisplayName("Deve excluir a transferência e registrar a exclusão")
        void shouldDeleteAndRegisterTheDeletion() {
            Transfer transfer = TransferTestDataBuilder.paidTransfer();
            when(transferSelector.getTransferByUserIdAndIdForUpdate(transfer.getId())).thenReturn(transfer);
            stubBalance(transfer.getSourceAccountId(), "0.00");
            stubBalance(transfer.getDestinationAccountId(), "100.00");

            transferService.delete(transfer.getId());

            verify(transferRepository).delete(transfer);
            verify(transferOutbox).transferDeleted(transfer);
            verify(transferEventsService).publishDeletedIfPaid(transfer);
        }

        @Test
        @DisplayName("Não deve excluir nem avisar ninguém quando uma das contas foi excluída")
        void shouldNotDeleteWhenAnAccountWasDeleted() {
            Transfer transfer = TransferTestDataBuilder.paidTransfer();
            when(transferSelector.getTransferByUserIdAndIdForUpdate(transfer.getId())).thenReturn(transfer);
            when(accountClient.getAccountSummaryInternal(transfer.getSourceAccountId())).thenReturn(
                    new AccountSummaryInternalDTO(transfer.getSourceAccountId(), "Conta", BanksEnum.C6_BANK,
                            new BigDecimal("1000.00"), true));

            TransferDomainException exception = assertThrows(TransferDomainException.class,
                    () -> transferService.delete(transfer.getId()));

            assertEquals(TransferErrorCode.DELETED_ACCOUNT_TRANSFER.getMessage(), exception.getMessage());
            verifyNoInteractions(transferRepository, transferOutbox, transferEventsService);
        }
    }

    @Nested
    @DisplayName("Restaurar")
    class Restore {

        @Test
        @DisplayName("Deve restaurar uma transferência excluída e registrar a restauração")
        void shouldRestoreADeletedTransfer() {
            Transfer transfer = TransferTestDataBuilder.paidTransfer();
            transfer.setDeleted(true);
            when(transferSelector.getTransferByUserIdAndIdIncludingDeletedForUpdate(transfer.getId())).thenReturn(transfer);
            stubBalance(transfer.getSourceAccountId(), "100.00");
            stubBalance(transfer.getDestinationAccountId(), "0.00");

            transferService.restore(transfer.getId());

            assertFalse(transfer.isDeleted());
            verify(transferOutbox).transferChanged(transfer);
            verify(transferEventsService).publishRestoredIfPaid(transfer);
        }

        @Test
        @DisplayName("Não deve restaurar uma transferência que não está excluída")
        void shouldNotRestoreAnActiveTransfer() {
            Transfer transfer = TransferTestDataBuilder.paidTransfer();
            when(transferSelector.getTransferByUserIdAndIdIncludingDeletedForUpdate(transfer.getId())).thenReturn(transfer);

            TransferDomainException exception = assertThrows(TransferDomainException.class,
                    () -> transferService.restore(transfer.getId()));

            assertEquals(TransferErrorCode.RESTORE_TRANSFER_NOT_DELETED.getMessage(), exception.getMessage());
            verifyNoInteractions(transferRepository, transferOutbox);
        }
    }
}
