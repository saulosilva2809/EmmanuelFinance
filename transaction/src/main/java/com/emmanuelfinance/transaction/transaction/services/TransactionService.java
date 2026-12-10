package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.IdempotencyDataDTO;
import com.emmanuelfinance.transaction.transaction.dtos.ResponseTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.scheduler.TransactionSchedulerService;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final SecurityUtils securityUtils;
    private final TransactionMapper transactionMapper;
    private final TransactionSelector transactionSelector;
    private final IdempotencyService idempotencyService;
    private final TransactionValidator transactionValidator;
    private final TransactionOutboxEventsService transactionOutboxEventsService;
    private final TransactionSchedulerService transactionSchedulerService;
    private final TransactionOutbox transactionOutbox;

    // transação agendada espera a data (pendente); a que não é agendada nasce processando, até a conta ou o cartão confirmar
    private void setTransactionStatus(Transaction transaction) {
        if (Boolean.TRUE.equals(transaction.isScheduled())) {
            transaction.setStatus(StatusTransactionEnum.PENDING);
        } else {
            transaction.setStatus(StatusTransactionEnum.PROCESSING);
        }
    }

    @Transactional
    public ResponseTransactionDTO create(CreateTransactionDTO data) {
        UUID userId = securityUtils.getCurrentUserId();

        transactionValidator.create.validate(data);

        String idempotencyKey = idempotencyService.generateKey(IdempotencyDataDTO.builder()
                .userId(userId)
                .accountId(data.accountId())
                .categoryId(data.categoryId())
                .creditCardId(data.creditCardId())
                .amount(data.amount())
                .date(data.date())
                .description(data.description())
                .build());

        idempotencyService.validateAndLock(idempotencyKey);

        Transaction transaction = transactionMapper.toEntity(data);
        transaction.setUserId(userId);
        transaction.setIdempotencyKey(idempotencyKey);
        setTransactionStatus(transaction);

        if (transaction.getDate() == null) {
            transaction.setDate(LocalDateTime.now());
        }

        // salva no mongo e postgres
        Transaction savedTransaction = transactionRepository.save(transaction);
        transactionOutbox.transactionChanged(savedTransaction);

        // se está marcada para agendar, chama o schedule para marcar o agendamento
        if (savedTransaction.isScheduled()) {
            transactionSchedulerService.schedule(savedTransaction.getId(), savedTransaction.getDate());
        }

        // só transação paga avisa os outros serviços; a agendada avisa quando for executada
        transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(savedTransaction);
        return transactionMapper.toResponseDTO(savedTransaction);
    }

    @Transactional
    public ResponseTransactionDTO update(UUID transactionId, UpdateTransactionDTO data) {
        Transaction transaction = transactionSelector.getTransactionByUserIdAndIdForUpdate(transactionId);

        // compra no cartão mexe em limite e fatura, então não pode ser alterada
        if (transaction.getCreditCardId() != null) {
            throw new TransactionDomainException(TransactionErrorCode.CARD_TRANSACTIONS_CANNOT_BE_CHANGED);
        }

        // guarda os valores de antes, porque o aviso de atualização leva o antes e o depois
        UUID oldAccountId = transaction.getAccountId();
        BigDecimal oldAmount = transaction.getAmount();
        TypeTransactionEnum oldType = transaction.getType();
        StatusTransactionEnum oldStatus = transaction.getStatus();

        transactionValidator.update.validate(transaction, data);

        transactionMapper.updateEntityFromDTO(data, transaction);
        Transaction updatedTransaction = transactionRepository.saveAndFlush(transaction);

        // publica evento de transaction alterada
        transactionOutbox.transactionChanged(updatedTransaction);

        // valida se está agendado e continua pendente
        if (StatusTransactionEnum.PENDING.equals(transaction.getStatus()) && updatedTransaction.isScheduled()) {

            // marca um agendamento novo para refletir mudanças nas datas (se houver)
            transactionSchedulerService.schedule(updatedTransaction.getId(), updatedTransaction.getDate());
        }

        // publica um evento outbox informando que a transação foi alterada
        transactionOutboxEventsService.publishTransactionUpdatedEventIfPaid(
                updatedTransaction,
                oldAccountId,
                oldAmount,
                oldType,
                oldStatus
        );

        return transactionMapper.toResponseDTO(updatedTransaction);
    }

    @Transactional
    public void delete(UUID transactionId) {
        Transaction transaction = transactionSelector.getTransactionByUserIdAndIdForUpdate(transactionId);
        transactionValidator.delete.validate(transaction);

        transactionRepository.delete(transaction);
        transactionOutbox.transactionDeleted(transaction);

        // evento de transação deletada
        transactionOutboxEventsService.publishTransactionDeletedEventIfPaid(transaction);
    }

    @Transactional
    public void restore(UUID transactionId) {
        Transaction transaction = transactionSelector.getTransactionByIdAndUserIncludingDeletedForUpdate(transactionId);
        transactionValidator.restore.validate(transaction);

        transaction.setDeleted(false);
        transactionRepository.saveAndFlush(transaction);
        transactionOutbox.transactionChanged(transaction);

        // evento de transação restaurada
        transactionOutboxEventsService.publishTransactionRestoreEventIfPaid(transaction);
    }

    @Transactional
    public void pay(UUID transactionId) {
        Transaction transaction = transactionSelector.getTransactionByUserIdAndIdForUpdate(transactionId);

        transactionValidator.pay.validate(transaction);

        transaction.setStatus(StatusTransactionEnum.PROCESSING);
        transaction.setScheduled(false);
        transaction.setDate(LocalDateTime.now());
        transactionSchedulerService.cancelAfterCommit(transactionId);

        Transaction updatedTransaction = transactionRepository.saveAndFlush(transaction);

        // salva a transação alterada no mongo
        transactionOutbox.transactionChanged(updatedTransaction);

        // publica um evento no kafka avisando que uma transação foi paga
        transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(updatedTransaction);
    }
}
