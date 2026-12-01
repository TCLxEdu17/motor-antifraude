# Motor de Detecção de Transações Suspeitas

Motor em tempo real que consome eventos de transação, avalia regras de fraude configuráveis e publica alertas para a equipe antifraude (canal interno) e para o cliente (push), com meta de **até 500 ms do recebimento ao alerta** e **25 mil transações por segundo no pico**.

> Case técnico de Engenharia de Software Backend. Não é uma implementação produtiva: as simplificações estão em [docs/LIMITACOES.md](docs/LIMITACOES.md). O uso de IA está declarado em [docs/USO-DE-IA.md](docs/USO-DE-IA.md).

## Em uma frase

Kafka particionado por conta entrega as transações; o **detection-service** processa cada lote em paralelo por conta, busca o contexto do cliente no Redis numa única ida (script Lua), avalia as regras (uma DSL em JSON, trocável sem redeploy) e publica o alerta; o **notification-service**, isolado, avisa o cliente nos casos graves.

```mermaid
flowchart LR
    SRC[Serviços internos<br/>cartões, Pix, app] -->|fraud.transactions.v1<br/>chave = conta| DET
    subgraph DET[detection-service]
      direction TB
      C[Consumidor<br/>lote + paralelismo por conta] --> UC[Caso de uso<br/>idempotência → contexto → regras]
    end
    UC <-->|1 ida: script Lua| R[(Redis<br/>contexto do cliente)]
    UC -->|fraud.alerts.v1| ALR{{Alertas}}
    UC -.->|fraud.decisions.v1<br/>todas as decisões| LAKE[(Lake: auditoria,<br/>falso positivo, backtesting)]
    ALR --> AF[Equipe e sistemas<br/>antifraude]
    ALR --> NOT[notification-service<br/>timeout, retry, circuit breaker]
    NOT --> PUSH[Provedor de push]
    ADM[Admin de regras] -->|fraud.rules.v1<br/>compactado| DET
```

## O que está implementado

| Requisito do case | Como foi atendido | Onde |
| --- | --- | --- |
| Receber eventos em tempo real | Kafka, commit manual por lote, paralelismo por conta com ordem preservada | `TransactionConsumerRunner`, `KeyOrderedBatchExecutor` |
| Lógica de detecção | Regras sem estado e com estado (velocidade, soma em janela, deslocamento impossível, dispositivo novo, threshold pelo perfil), compostas com `all`/`any`/`not`, score 0–100 | `fraud-core/domain/rule`, `enrich.lua` |
| Alertas internos e externos | Tópico de alertas (interno) + serviço de notificação push (externo) | `KafkaAlertPublisher`, `notification-service` |
| Funcionar com dependência fora | Redis fora → modo degradado (regras sem estado seguem); push fora → circuit breaker + DLQ + reprocessamento | `DetectTransactionService`, `PushGateway` |
| Idempotência e alerta sem duplicata | Evento processado marcado após publicar; contexto idempotente por evento (retrato); `alertId` determinístico; produtor Kafka idempotente; push com `Idempotency-Key` | ver [DECISOES](docs/DECISOES.md#d07) |
| Regras sem redeploy | DSL JSON validada, versionada, distribuída por tópico compactado, troca atômica; modo sombra e kill switch por regra | `RulesAdminResource`, `RuleSetTopicListener` |
| Observabilidade e SRE | Métricas de negócio (Micrometer/Prometheus), traces OpenTelemetry atravessando o Kafka, dashboard Grafana, alertas com runbook | [docs/OPERACAO.md](docs/OPERACAO.md) |
| Segurança e LGPD | Dados tokenizados, nada pessoal em métrica, log ou notificação; desenho de mTLS, KMS, ACL | [docs/SEGURANCA.md](docs/SEGURANCA.md) |

## Demonstração visual

A pasta `web/` tem uma interface estática que roda o motor de regras no navegador (mesma DSL), pronta para a Vercel: *Root Directory* = `web`, sem build. Ver [web/README.md](web/README.md).

## Como rodar

Pré-requisitos: Java 21, Maven 3.9, Docker.

```bash
# 1. compilar e testar
mvn clean verify

# 2. subir tudo (Kafka, Redis, os dois serviços, mock de push, Prometheus, Grafana)
mvn -DskipTests package
docker compose up -d --build

# 3. gerar carga com 1% de cenários suspeitos
mvn -pl load-generator exec:java -Dexec.args="--tps 2000 --seconds 60 --accounts 50000 --fraud-pct 1"
```

| Endereço | O quê |
| --- | --- |
| http://localhost:3000 | Grafana (admin/admin) → pasta Antifraude → "Motor antifraude" |
| http://localhost:9090/alerts | Alertas operacionais do Prometheus |
| http://localhost:8080/admin/rules | Regras em uso |
| http://localhost:8080/q/health | Health (liveness e readiness) |
| http://localhost:8080/q/metrics | Métricas |

## Roteiro de demonstração (5 minutos)

```bash
# terminal 1: alertas chegando
./scripts/watch-alerts.sh

# terminal 2: cenários
./scripts/send-suspicious.sh viagem     # SP e, 20 min depois, Lisboa → deslocamento impossível
./scripts/send-suspicious.sh rajada     # 8 compras no mesmo minuto
./scripts/send-suspicious.sh repetido   # mesmo evento 3x → UM alerta só

# trocar regras sem redeploy (v2: limite de valor menor, regra nova em sombra)
curl -X PUT localhost:8080/admin/rules -H 'X-Admin-Key: demo-key' \
     -H 'Content-Type: application/json' --data @infra/rules/ruleset-v2.json
curl -s localhost:8080/admin/rules | jq .version          # 2, em segundos

# kill switch: desligar uma regra que está gerando falso positivo
curl -X POST 'localhost:8080/admin/rules/valor-alto/mode?mode=DISABLED' -H 'X-Admin-Key: demo-key'

# derrubar o Redis: a detecção continua, em modo degradado
docker compose stop redis && ./scripts/send-suspicious.sh risco && docker compose start redis

# derrubar o provedor de push: alertas seguem; notificações vão para a DLQ e voltam depois
docker compose stop push-provider && ./scripts/send-suspicious.sh viagem
docker compose start push-provider
curl -X POST localhost:8081/admin/notifications/dlq/redrive -H 'X-Admin-Key: demo-key'
```

## Estrutura

```
fraud-core/            núcleo sem framework, em camadas: domain, application (casos de uso e portas), infrastructure
detection-service/     Quarkus: Kafka, Redis (Lua), admin de regras, métricas, tracing, health
notification-service/  Quarkus: consumo de alertas, push com resiliência, DLQ e reprocessamento
load-generator/        carga com cenários normais e suspeitos
infra/                 tópicos, Prometheus (+ alertas), Grafana, mock de push, regras de exemplo
scripts/               demonstração e teste de contrato do Lua
web/                   interface de demonstração (estática, publicável na Vercel)
docs/                  arquitetura, decisões, testes, segurança, operação, limitações, perguntas
```

O código segue **Clean Architecture** (portas e adaptadores): `infrastructure/adapters → application → domain`. O motor de regras e os casos de uso não conhecem Kafka, Redis nem Quarkus, e a regra de dependência é verificada por ArchUnit no `mvn verify`. Trocar o Redis por outro store, ou o Kafka por Kinesis, é escrever um adaptador. Pacotes, SOLID e o que mudou: [docs/CLEAN-ARCHITECTURE.md](docs/CLEAN-ARCHITECTURE.md).

## Números medidos

Medidos no ambiente de desenvolvimento (2 vCPUs), **só o núcleo, sem rede**. Não substituem um teste de carga com Kafka e Redis reais, que é o próximo passo (ver [docs/TESTES.md](docs/TESTES.md)).

| Medida | Resultado |
| --- | --- |
| Motor de regras, 1 thread, 9 regras | ~1,7 milhão de avaliações/s · p99 = 2 µs |
| Caso de uso completo, stores em memória, lotes de 500 | ~138 mil eventos/s |

A conclusão é que a lógica de decisão gasta microssegundos; o orçamento de 500 ms é consumido por I/O (Kafka e Redis), e é ali que estão as decisões de desenho. O orçamento de latência está em [docs/ARQUITETURA.md](docs/ARQUITETURA.md#orcamento).

## Documentação

| Documento | Conteúdo |
| --- | --- |
| [ARQUITETURA](docs/ARQUITETURA.md) | Componentes, fluxo, dimensionamento, orçamento de latência, modos de falha |
| [DECISOES](docs/DECISOES.md) | Cada decisão técnica, o porquê, as alternativas e os trade-offs |
| [REGRAS-DSL](docs/REGRAS-DSL.md) | Referência da linguagem de regras |
| [TESTES](docs/TESTES.md) | Estratégia de testes, o que foi executado e o que falta |
| [SEGURANCA](docs/SEGURANCA.md) | Segurança ponta a ponta e LGPD |
| [OPERACAO](docs/OPERACAO.md) | SLOs, painéis, alertas e runbooks dos incidentes |
| [LIMITACOES](docs/LIMITACOES.md) | Simplificações e evoluções |
| [USO-DE-IA](docs/USO-DE-IA.md) | Como e onde a IA foi usada |
| [PERGUNTAS](docs/PERGUNTAS.md) | Perguntas prováveis da banca, com respostas |
