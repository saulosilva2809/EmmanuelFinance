package com.emmanuelfinance.transaction.transaction.query;

import com.emmanuelfinance.transaction.transaction.query.TransactionDocument;
import com.emmanuelfinance.transaction.transaction.query.TransactionDocumentRepository;
import com.emmanuelfinance.transaction.transaction.query.TransactionProjector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransactionProjector")
class TransactionProjectorTest {

    @Mock
    private TransactionDocumentRepository transactionDocumentRepository;

    @InjectMocks
    private TransactionProjector transactionProjector;

    @Test
    @DisplayName("Deve gravar a foto da transação no Mongo")
    void shouldSaveTheSnapshotInMongo() {
        TransactionDocument snapshot = new TransactionDocument();
        snapshot.setId(UUID.randomUUID());

        transactionProjector.project(snapshot);

        verify(transactionDocumentRepository).save(snapshot);
    }
}
