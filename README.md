# EmmanuelFinance

Sistema de finanças pessoais construído em microsserviços: contas, categorias, cartões de crédito, faturas, receitas,
despesas e transferências.

> Projeto de estudo, em desenvolvimento. Ainda não há interface gráfica: o uso é pela API.

## Funcionalidades

- Cadastro e autenticação de usuários.
- Contas bancárias, poupança, investimento e dinheiro, com saldo atualizado pelas movimentações.
- Categorias de receita e de despesa.
- Cartões de crédito com limite, compras parceladas, faturas e pagamento total ou parcial.
- Transações à vista ou agendadas.
- Transferências entre contas.
- Exclusão com restauração em todos os cadastros financeiros.

**Planejado:** painel de indicadores, transações recorrentes, orçamentos e relatórios.

## Serviços

| Serviço | Responsabilidade | Porta |
|---------|------------------|-------|
| `auth` | usuários e login | 8000 |
| `account` | contas e saldos | 8002 |
| `category` | categorias | 8004 |
| `creditcard` | cartões, faturas e pagamentos | 8005 |
| `transaction` | transações e transferências | 8006 |
| `dashboard` | painel (ainda sem funcionalidades) | 8003 |

Os módulos `shared` e `config` reúnem o código comum. O Keycloak atende na porta 8001 e, por HTTPS, em
`https://sso.emmanuelfinance.localhost`.

Todos os serviços também atendem por HTTPS em um só endereço, `https://api.emmanuelfinance.localhost`, pelo proxy
[Caddy](Caddyfile). As portas da tabela só aceitam chamadas do próprio computador, em HTTP, para desenvolvimento.

## Tecnologias

Java 21, Spring Boot 3.3, Maven multi-módulo, PostgreSQL com Flyway, MongoDB, Apache Kafka, Redis, Keycloak (OAuth2
com JWT), OpenFeign, MapStruct, Lombok, JUnit, Docker Compose e Caddy.

## Arquitetura

- **Um banco por serviço.** Os serviços conversam por Kafka (eventos) e por HTTP (consultas), sem acessar o banco um
  do outro.
- **CQRS** nos serviços financeiros: a escrita vai para o PostgreSQL, e a leitura vem do MongoDB.
- **Transactional Outbox:** o que precisa acontecer depois de salvar (publicar um evento, atualizar a leitura) é
  registrado na mesma transação do dado e entregue em seguida, sem se perder se algo estiver fora do ar.
- **Consistência entre serviços:** eventos repetidos são ignorados; quando uma operação falha, ela é tentada de novo,
  enviada para uma fila de mensagens mortas e desfeita no serviço de origem.
- **Confirmação do saldo:** transações e transferências novas ficam como "processando" e só aparecem como pagas depois
  que o dono do saldo ou do limite confirma.
- **Cache** no Redis para as consultas.
- **Limite de chamadas** por pessoa (`429` para quem passa do limite) e bloqueio temporário depois de várias senhas erradas.
- **Segurança:** todo acesso exige um token emitido pelo Keycloak, e cada pessoa só enxerga os próprios dados.

```
 cliente ──HTTPS + token──▶ Caddy ──▶ serviço ──▶ PostgreSQL (dado + outbox)
                                                         │
                                                         ├──▶ MongoDB (leitura)
                                                         └──▶ Kafka ──▶ outros serviços
```

## Como rodar

### Pré-requisitos

- Docker com Docker Compose
- Java 21 (só para rodar um serviço fora do Docker ou rodar os testes)
- Bancos PostgreSQL e MongoDB para os serviços que não têm banco no Compose

### Configuração

Crie um arquivo `.env` na raiz com as variáveis usadas no [docker-compose.yml](docker-compose.yml). Nunca versione o
`.env`. Ele se divide em:

| Grupo | Variáveis |
|-------|-----------|
| Keycloak | `KC_BOOTSTRAP_ADMIN_USERNAME`, `KC_BOOTSTRAP_ADMIN_PASSWORD`, `KC_REALM`, `KC_CLIENT_ID`, `KC_CLIENT_SECRET`, `KC_AUTH_SERVER_URL` (dentro do Docker: `http://keycloak-server:8080`), `KC_EXTERNAL_AUTH_SERVER_URL` (de fora: `https://sso.emmanuelfinance.localhost`; é o emissor do token), `DB_KEYCLOAK_NAME`, `DB_KEYCLOAK_USERNAME`, `DB_KEYCLOAK_PASSWORD` (Postgres próprio, no contêiner `db-keycloak`) |
| Redis | `REDIS_HOST` (`redis`), `REDIS_PORT` |
| MongoDB | `MONGODB_URI` (um cluster para todos) |
| Endereços dos serviços | `USER_SERVICE_URL`, `ACCOUNT_SERVICE_URL`, `CATEGORY_SERVICE_URL`, `CREDIT_CARD_SERVICE_URL`, `TRANSACTION_SERVICE_URL`, sempre com o nome no Compose (`http://account-server:8080`) |
| Um grupo por serviço | `auth`: `DB_AUTH_NAME`, `DB_AUTH_USERNAME`, `DB_AUTH_PASSWORD`, `DB_AUTH_PORT`. Os outros: `DB_<SERVIÇO>_URL`, `DB_<SERVIÇO>_USERNAME`, `DB_<SERVIÇO>_PASSWORD` e `MONGODB_<SERVIÇO>_DATABASE`, com `<SERVIÇO>` igual a `ACCOUNT`, `CATEGORY`, `CREDITCARD` ou `TRANSACTION` |

No Keycloak, crie o realm e o client usados nas variáveis `KC_REALM`, `KC_CLIENT_ID` e `KC_CLIENT_SECRET`.

### Subir o sistema

```bash
docker compose up -d
```

O código é compilado dentro do Docker e as imagens são reconstruídas a cada subida, então não é preciso gerar os
pacotes antes. A primeira vez demora alguns minutos, enquanto as dependências são baixadas. Ao iniciar, cada serviço
aplica as suas migrations no banco configurado.

Dentro do Compose os serviços usam o Kafka em `kafka:29092`; quem roda fora dele usa `localhost:9092`.

### Acessar por HTTPS

O Caddy cria o próprio certificado e redireciona `http://` para `https://`. As rotas `/internal/**`, usadas só entre os
serviços, respondem `404` por esse endereço.

1. O Windows não resolve nomes `.localhost` para todos os programas. Adicione ao arquivo `hosts`:

   ```
   127.0.0.1 api.emmanuelfinance.localhost
   127.0.0.1 sso.emmanuelfinance.localhost
   ```

2. Copie o certificado raiz do Caddy para fora do projeto e marque-o como confiável no sistema ou no cliente de API:

   ```bash
   docker compose cp caddy:/data/caddy/pki/authorities/local/root.crt <pasta>/caddy-root.crt
   ```

Depois de alterar o `Caddyfile`, rode `docker compose restart caddy`.

### Rodar um serviço fora do Compose

Para depurar um serviço na IDE, pare o contêiner dele (`docker compose stop transaction-server`, por exemplo) e rode-o
com as variáveis de ambiente apontando para `localhost` (Kafka em `localhost:9092`, `KC_AUTH_SERVER_URL` em
`http://localhost:8001` e os outros serviços pelas portas da tabela). O `KC_EXTERNAL_AUTH_SERVER_URL` não muda, porque é o
endereço que vem escrito no token:

```bash
./mvnw install -DskipTests
```

```bash
./mvnw -pl transaction spring-boot:run
```

## Testes

Os testes usam banco em memória e não dependem da infraestrutura.

```bash
./mvnw test
```

```bash
./mvnw -pl account -am test
```
