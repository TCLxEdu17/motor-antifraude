# Limitações e evoluções

## Simplificações do case

| Simplificação | Em produção |
| --- | --- |
| JSON nos tópicos | Avro/Protobuf com Schema Registry |
| Admin com chave fixa | OIDC, papel específico, aprovação em duas etapas |
| Perfil do cliente semeado pelo gerador | CDC da base de clientes para o Redis |
| Provedor de push simulado (WireMock) | Provedor real (FCM/APNs ou interno) |
| Um nó de Kafka e um Redis | MSK com 3 AZs; ElastiCache em cluster com réplicas |
| Sem TLS no docker-compose | TLS/mTLS em tudo (ver SEGURANCA) |
| Módulos Quarkus não compilados no ambiente de montagem | `mvn clean verify` na máquina de desenvolvimento |

## Limitações conhecidas

- **Modo degradado deixa passar fraude** que só as regras com estado pegariam. Os eventos ficam no Kafka, mas não há reprocessamento automático do período.
- **Deduplicação de 2 h:** reenvio muito tardio é reavaliado (o `alertId` evita alerta duplicado no consumidor).
- **Partição quente:** uma conta de altíssimo volume concentra carga.
- **Score aditivo** não captura interações não lineares.
- **Janela de silêncio** pode esconder do cliente um segundo evento grave diferente em 10 minutos.
- **Condição nova na DSL exige código** (proposital).
- **Sem testes de integração, carga e caos com infraestrutura real** (ver TESTES).

## Evoluções, por prioridade

1. Testes de integração (Testcontainers), carga a 25 mil TPS e caos.
2. Reprocessamento automático do período degradado.
3. Backtesting de regra sobre o lake antes de sair de sombra; interface para analistas.
4. Agregação de alertas em incidentes (um caso por conta, atualizado).
5. Modelo de ML como sinal adicional (`modelScore`), com fallback para indeterminado.
6. Schema Registry e `LogAppendTime` no tópico de entrada.
7. Confluent Parallel Consumer no lugar do executor próprio.
8. **Transações iniciadas por agentes de IA** (ver abaixo).
9. Multi-região (ativo-passivo) e, se o motor passar a bloquear transações, política de falha por produto.

## Evolução: transações iniciadas por agentes de IA

Bancos brasileiros já testam compras feitas por agentes de IA em nome do cliente (programas como o Agentic Ready da Visa). Para o motor, isso muda três coisas:

| Ponto | O que muda no motor |
| --- | --- |
| **Quem está agindo** | A transação ganha campos opcionais: `initiator` (`CUSTOMER` ou `AGENT`), `agentId` e o mandato que o cliente deu (limite por compra, categorias permitidas, validade). Viram condições novas na DSL: `{ "initiator": { "eq": "AGENT" } }`, `{ "amount": { "gt": { "mandateLimit": 1 } } }`, `{ "mcc": { "notIn": { "mandate": "allowedMcc" } } }` |
| **Comportamento diferente** | Agente repete consulta e compra em sequência; a regra de rajada de humano vira falso positivo. Contadores de velocidade separados por quem iniciou (`txCount` por `initiator`) e thresholds próprios para agentes |
| **Mandato revogado** | A revogação chega por evento (tópico compactado, como as regras) e entra no contexto do Redis; compra de agente com mandato revogado é alerta grave imediato |
| **Retry depois de timeout** | Já coberto: `eventId` estável e `alertId` determinístico. O mesmo vale para a origem: o pedido de pagamento do agente precisa de chave de idempotência |
| **Explicabilidade** | O alerta e a decisão registram o agente e o cliente que autorizou, nunca só uma conta técnica |
| **Capacidade** | Agentes multiplicam consultas mais que compras; o motor só vê compras, mas picos de retentativa entram no teste de carga (2x o pico) |
