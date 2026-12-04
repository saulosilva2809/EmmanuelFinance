package com.emmanuelfinance.transaction.transfer;

import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferDomainException;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TransferSelector {

    private final TransferRepository transferRepository;
    private final SecurityUtils securityUtils;

    public Transfer getTransferByUserIdAndIdForUpdate(UUID transferId) {
        UUID userId = securityUtils.getCurrentUserId();

        return transferRepository.findByIdAndUserIdForUpdate(transferId, userId)
                .orElseThrow(() -> new TransferDomainException(TransferErrorCode.TRANSFER_NOT_FOUND));
    }

    public Transfer getTransferByIdForUpdate(UUID transferId) {
        return transferRepository.findByIdForUpdate(transferId)
                .orElseThrow(() -> new TransferDomainException(TransferErrorCode.TRANSFER_NOT_FOUND));
    }

    public Transfer getTransferByUserIdAndIdIncludingDeletedForUpdate(UUID transferId) {
        UUID userId = securityUtils.getCurrentUserId();

        return transferRepository.findByIdAndUserIdForUpdateIncludingDeleted(transferId, userId)
                .orElseThrow(() -> new TransferDomainException(TransferErrorCode.TRANSFER_NOT_FOUND));
    }
}
