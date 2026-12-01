# Arquitetura em camadas (Clean Architecture)

Este documento descreve como o código está organizado, por que, e como a regra de dependência é **garantida por teste**, e não por disciplina.

## A regra

```mermaid
flowchart LR
    subgraph INFRA[infrastructure + adapters]
      direction TB
      I1[Kafka · Redis · REST · Micrometer · OpenTelemetry]
      I2[Jackson · memória · contratos · concorrência]
    end
    subgraph APP[application]
      direction TB
      A1[port.in — casos de uso]
      A2[service — implementação]
      A3[port.out — o que o núcleo precisa]
    end
    subgraph DOM[domain]
      D1[transaction · rule · alert]
    end
    INFRA -->|depende de| APP -->|depende de| DOM
```

**As setas só apontam para dentro.** O domínio não conhece a aplicação; a aplicação não conhece nenhuma tecnologia. Quem liga tudo é o *composition root* (`CoreWiring`, `NotificationWiring`), o único lugar que enxerga as duas pontas.

## Camadas e pacotes

### `fraud-core` (sem Kafka, Redis, Quarkus)

| Camada | Pacote | O que tem | Pode depender de |
| --- | --- | --- | --- |
| Domínio | `domain.transaction` | `Transaction`, `Channel`, `Features`, `TimeWindow`, `Geo` | nada |
| | `domain.rule` | `Rule`, `RuleSet`, `Condition` (árvore selada), `RuleEngine`, `Evaluation`, `Truth`, `Severity` | `domain.transaction` |
| | `domain.alert` | `Alert` | `domain.rule`, `domain.transaction` |
| Aplicação | `application.port.in` | Casos de uso: `DetectTransactionUseCase`, `NotifyCustomerUseCase`, `ManageRuleSetUseCase` | domínio |
| | `application.port.out` | O que o núcleo precisa do mundo: `FeatureStore`, `IdempotencyStore`, `AlertPublisher`, `DecisionLog`, `NotificationGateway`, `NotificationLog`, `RuleSetParser`, `RuleSetPublisher`... | domínio |
| | `application.service` | `DetectTransactionService`, `NotifyCustomerService`, `RuleSetManagementService`, `RuleSetRegistry` e os decoradores de falha | portas e domínio |
| | `application.model` / `exception` | `DetectionResult`, `NotificationStatus`, `RuleSetSnapshot`, `InvalidRuleSetException`... | domínio |
| Infraestrutura | `infrastructure.json` | `JacksonRuleSetParser`, `JacksonRuleSetDocumentEditor` | aplicação, domínio |
| | `infrastructure.contract` | `TransactionMessage`, `AlertMessage`: o formato no fio | aplicação, domínio |
| | `infrastructure.memory` | Adaptadores em memória e *no-op* (testes e benchmark) | aplicação, domínio |
| | `infrastructure.concurrent` / `security` | `KeyOrderedBatchExecutor`, `RetryWithBackoff`, `AdminKey` | — |

### Serviços (Quarkus)

```
detection-service
├── adapter/in/kafka    TransactionConsumerRunner, TransactionDecoder, TracedDetection, RuleSetTopicListener
├── adapter/in/rest     RulesAdminResource
├── adapter/in/health   HealthChecks
├── adapter/out/kafka   KafkaAlertPublisher, KafkaDecisionLog, DlqPublisher, KafkaRuleSetPublisher
├── adapter/out/redis   RedisFeatureStore, RedisIdempotencyStore
├── adapter/out/metrics MicrometerDetectionMetrics
├── infrastructure      KafkaClients, JedisProducer, TraceHeaders
└── config              CoreWiring            ← composition root

notification-service
├── adapter/in/kafka    AlertConsumerRunner, AlertRecordHandler, DlqRedriver
├── adapter/in/rest     DlqRedriveResource
├── adapter/out/kafka   NotificationDlq
├── adapter/out/push    PushGateway, PushProviderClient
├── adapter/out/redis   RedisNotificationLog
├── infrastructure      NotificationKafkaClients
└── config              NotificationWiring    ← composition root
```

*Adaptador de entrada* (`adapter.in`) traduz o mundo para uma chamada ao caso de uso. *Adaptador de saída* (`adapter.out`) implementa uma porta de saída.

## Como a regra é garantida

Testes ArchUnit rodam no `mvn verify`; se alguém violar a regra, o build quebra.

| Teste | Garante |
| --- | --- |
| `ArchitectureTest` (core) | domínio não depende de aplicação nem de infraestrutura; aplicação não depende de infraestrutura; domínio e aplicação não importam Jackson, Kafka, Redis, Quarkus, Micrometer nem OpenTelemetry; portas são interfaces; sem ciclos entre subpacotes |
| `AdapterArchitectureTest` (cada serviço) | saída não conhece entrada; infraestrutura não conhece adaptadores; adaptador de entrada chama a porta (`UseCase`), nunca a implementação (`Service`) |

O primeiro rodar dessas regras já achou duas violações reais, corrigidas: uma porta de entrada referenciava um tipo do serviço (ciclo), e as constantes `NOOP` eram classes dentro das interfaces de porta.

## SOLID, onde aparece

| Princípio | Onde |
| --- | --- |
| **S**: responsabilidade única | `TransactionConsumerRunner` fazia consumo, conversão, tracing, retry e DLQ; agora só consome. Conversão em `TransactionDecoder`, trace e retry em `TracedDetection`/`RetryWithBackoff`, DLQ em `DlqPublisher`. O controller REST deixou de conter regra de negócio (foi para `RuleSetManagementService`). `DetectTransactionService` deixou a política de falha para os decoradores |
| **O**: aberto/fechado | Nova regra é dado (DSL); nova condição é um caso novo na interface `sealed`. Novo canal de alerta ou novo store é um adaptador, sem mexer no núcleo |
| **L**: substituição de Liskov | `FailOpenFeatureStore` e `FailOpenIdempotencyStore` são `FeatureStore`/`IdempotencyStore` e podem substituir o original em qualquer lugar; adaptadores em memória e reais passam pelos mesmos testes de contrato |
| **I**: segregação de interfaces | Portas pequenas e específicas (`AlertPublisher` tem um método). `RuleSetProvider` (ler) separado de `ManageRuleSetUseCase` (administrar) |
| **D**: inversão de dependência | O núcleo define as portas; a infraestrutura as implementa. Adaptadores de entrada recebem interfaces (`DetectTransactionUseCase`), não classes concretas |

## O que mudou, antes e depois

| Antes | Depois | Por quê |
| --- | --- | --- |
| `domain` ↔ `rules` dependiam um do outro (ciclo) | `domain.transaction`, `domain.rule`, `domain.alert`, em um sentido só | Domínio coeso e sem ciclo |
| `RuleSetRegistry` (em `rules`) dependia de uma porta da aplicação e do parser Jackson | Está em `application.service`, e recebe o parser por uma porta (`RuleSetParser`) | Domínio não pode depender de fora |
| Parser Jackson, memória e concorrência misturados ao núcleo | Em `infrastructure.*`, atrás de portas | Dá para trocar o formato da DSL sem tocar na aplicação |
| Casos de uso eram classes concretas | Interfaces `port.in`, e os serviços as implementam | Adaptadores dependem de abstração, e o teste fica trivial |
| Adaptadores serializavam os *records* de domínio direto | DTOs de contrato (`TransactionMessage`, `AlertMessage`) com mapeamento | O formato no fio evolui sem mexer no domínio, e uma mensagem malformada ainda é barrada pelas invariantes do domínio |
| Controller REST editava JSON, somava versão e decidia 404/409 | Controller só traduz HTTP; a decisão é de `RuleSetManagementService` | Regra de negócio testável sem HTTP |
| Política "na dúvida, processa" dentro do caso de uso | Decoradores `FailOpen*` | Caso de uso só orquestra; política de falha em um lugar só |
| `DetectTransactionService.Result` com `evaluation` nulo em duplicata | `DetectionResult` com `Optional` e fábricas (`duplicate()`, `clean()`, `alerted()`) | Sem `null` na fronteira |
| `NotifyCustomerService.Status` aninhado | `NotificationStatus` próprio | Tipo da porta de entrada não pode viver na implementação |
| Runner de notificação expunha `consumerProps` e `dlqTopic` ao controller, que abria um consumidor Kafka | `NotificationKafkaClients`, `NotificationDlq`, `AlertRecordHandler`, `DlqRedriver` | Controller não conhece Kafka |

## Defeito encontrado no teste de ponta a ponta

Ao subir a stack e derrubar o provedor de push, o reprocessamento da DLQ devolvia `0` com a mensagem na fila. A causa já existia antes da refatoração: o laço parava no primeiro `poll` vazio, que acontece enquanto o consumidor ainda entra no grupo. `DlqRedriver` agora espera a atribuição de partições e só considera a DLQ esvaziada depois de duas leituras vazias. Verificado: 1 push entregue com a chave de idempotência, e uma segunda execução não duplica.

## Trade-offs e limites

- **Uma biblioteca, três camadas por pacote, e não três módulos Maven.** O módulo Maven separado força a regra no compilador, mas triplica os `pom.xml` e a fiação. Aqui a regra é imposta pelo ArchUnit. Se a equipe crescer, dividir em `fraud-domain`, `fraud-application` e `fraud-infrastructure` é mecânico, porque as dependências já apontam para o lado certo.
- **O Jackson continua no `pom.xml` do `fraud-core`**, porque a infraestrutura de JSON mora nele. Domínio e aplicação não o importam (verificado).
- **Os decoradores de falha são montados dentro do construtor do `DetectTransactionService`**, e não pelo composition root. É uma simplificação: mantém a política de falha inegociável (ninguém monta o serviço sem ela), ao custo de a política não ser trocável de fora.
- **Os adaptadores não têm teste de integração com Kafka e Redis reais** (Testcontainers continua como próximo passo, em [TESTES](TESTES.md)). A verificação de ponta a ponta desta refatoração foi manual, com `docker compose`.
