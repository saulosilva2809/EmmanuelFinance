package com.emmanuelfinance.transaction.transaction.controllers;

import com.emmanuelfinance.shared.dto.PageResponseDTO;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.ResponseTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.TransactionFiltersDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.services.TransactionService;
import com.emmanuelfinance.transaction.transaction.query.TransactionQueryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;
    private final TransactionQueryService transactionQueryService;

    @PostMapping()
    public ResponseEntity<ResponseTransactionDTO> create(
            @Valid @RequestBody CreateTransactionDTO data
    ) {
        ResponseTransactionDTO response = transactionService.create(data);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ResponseTransactionDTO> view(
            @PathVariable UUID id
    ) {
        ResponseTransactionDTO response = transactionQueryService.view(id);
        return ResponseEntity.ok().body(response);
    }

    @GetMapping
    public ResponseEntity<PageResponseDTO<ResponseTransactionDTO>> list(
            TransactionFiltersDTO filters,
            @PageableDefault(
                    sort = "createdAt",
                    direction = Sort.Direction.DESC
            )
            Pageable pageable
    ) {
        PageResponseDTO<ResponseTransactionDTO> response = transactionQueryService.list(filters, pageable);
        return ResponseEntity.ok().body(response);
    }

    @GetMapping("/deleted")
    public ResponseEntity<PageResponseDTO<ResponseTransactionDTO>> listDeleted(
            TransactionFiltersDTO filters,
            @PageableDefault(
                    sort = "createdAt",
                    direction = Sort.Direction.DESC
            )
            Pageable pageable
    ) {
        PageResponseDTO<ResponseTransactionDTO> response = transactionQueryService.listDeleted(filters, pageable);
        return ResponseEntity.ok().body(response);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ResponseTransactionDTO> update(
            @PathVariable UUID id,
            @RequestBody UpdateTransactionDTO data
    ) {
        ResponseTransactionDTO response = transactionService.update(id, data);
        return ResponseEntity.ok().body(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        transactionService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/restore/{id}")
    public ResponseEntity<Void> restore(@PathVariable UUID id) {
        transactionService.restore(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/pay/{id}")
    public ResponseEntity<Void> pay(@PathVariable UUID id) {
        transactionService.pay(id);
        return ResponseEntity.noContent().build();
    }
}
