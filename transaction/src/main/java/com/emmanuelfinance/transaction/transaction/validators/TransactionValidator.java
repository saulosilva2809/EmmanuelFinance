package com.emmanuelfinance.transaction.transaction.validators;

import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class TransactionValidator {

    private final TransactionValidatorUtils utils;

    public final CreateValidations create = new CreateValidations();
    public final UpdateValidations update = new UpdateValidations();
    public final DeleteValidations delete = new DeleteValidations();
    public final RestoreValidations restore = new RestoreValidations();

    public class CreateValidations {
        public void validate(CreateTransactionDTO data) {
            utils.validateNegativeValue(data.amount());
            utils.validateInstallmentsWithoutCard(data.creditCardId(), data.installmentsCount());
            utils.validateCardTransactionType(data.creditCardId(), data.type());
            utils.validateScheduledCardPurchase(data.creditCardId(), data.scheduled());
            utils.validateCreditCardLimit(data.creditCardId(), data.amount());
            utils.validateInstallmentsCount(data.installmentsCount());
            // o dono da conta é conferido antes de olhar o saldo dela
            utils.validateAccountOwnership(data.accountId());
            utils.validateBalanceOnCreate(data);
            utils.validateCreditCardAccount(data.accountId(), data.creditCardId());
            utils.checkCategoryAndTransactionType(data.categoryId(), data.type());
            utils.validateScheduledDate(data.scheduled(), data.date());
        }
    }

    public class UpdateValidations {
        public void validate(Transaction existing, UpdateTransactionDTO data) {
            utils.validateNewAmount(existing, data);
            utils.validateNewAccountOwnership(existing, data);
            utils.validateNewCategory(existing, data);
            utils.validateSchedulingOfUnscheduled(existing, data);
            utils.validateDateWhenUnscheduling(data);
            utils.validateNewScheduledDate(existing, data);
            utils.validateBalanceAfterUpdate(existing, data);
        }
    }

    public class DeleteValidations {
        public void validate(Transaction transaction) {
            utils.checkIfIsNotInvoicePayment(transaction);
            utils.checkIfPurchaseIsNotPaid(transaction);
        }
    }

    public class RestoreValidations {
        public void validate(Transaction transaction) {
            utils.checkIfTransactionIsDeleted(transaction);
            utils.checkIfIsNotInvoicePayment(transaction);
            utils.validateFundsOnRestore(transaction);
        }
    }
}
