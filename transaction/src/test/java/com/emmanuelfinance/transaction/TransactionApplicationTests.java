package com.emmanuelfinance.transaction;

import com.emmanuelfinance.shared.outbox.OutboxRelay;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("TransactionApplication")
class TransactionApplicationTests {

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	@DisplayName("Deve subir o contexto da aplicação")
	void contextLoads() {
	}

	// sem o relay o Outbox grava mas nunca entrega nada, e nenhum erro aparece
	@Test
	@DisplayName("Deve registrar o relay do outbox como bean")
	void outboxRelayIsRegistered() {
		assertEquals(1, applicationContext.getBeansOfType(OutboxRelay.class).size());
	}

}
