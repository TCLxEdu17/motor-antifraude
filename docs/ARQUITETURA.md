# Arquitetura

O motor é um pipeline de eventos: as transações entram no Kafka, a detecção decide e publica alertas, e a notificação entrega ao cliente. Cada serviço escala e falha de forma independente, e nenhum evento é perdido quando uma dependência auxiliar cai.

## Contexto

```mermaid
flowchart LR
    subgraph Origem[Serviços internos]
      CART[Autorizador de cartões]
      PIX[Pix]
      APP[App e internet banking]
    end
    subgraph Motor[Motor antifraude]
      DET[detection-service]
      NOT[notification-service]
      ADM[Admin de regras]
    end
    CART & PIX & APP -->|eventos de transação| DET
    DET -->|alertas| AF[Equipe e sistemas antifraude]
    NOT -->|push| CLI[Cliente]
    DET -->|decisões| LAKE[(Lake / analytics)]
    ANALISTA[Analista de risco] -->|cria e ajusta regras| ADM
    CDC[Base de clientes] -.->|perfil via CDC| DET
```

O motor **não bloqueia a transação**: ele gera alertas. Essa premissa guia a decisão de falha (seguir avaliando com o que houver, em vez de parar). Se o case evoluir para bloqueio síncrono na autorização, o desenho muda; está discutido em [DECISOES](DECISOES.md#d15).

## Camadas

O código segue Clean Architecture: `infrastructure/adapters → application → domain`, com as setas só para dentro e a regra verificada no build. Detalhes, pacotes e SOLID em [CLEAN-ARCHITECTURE](CLEAN-ARCHITECTURE.md).

## Componentes

```mermaid
flowchart TB
    T[[fraud.transactions.v1<br/>64 partições · chave = conta]] --> CONS
    subgraph DET[detection-service · N instâncias]
      CONS[Consumidores Kafka<br/>1 por thread] --> EXEC[Executor por chave<br/>virtual threads, ordem por conta]
      EXEC --> UC[DetectTransactionUseCase]
      UC --> ENG[RuleEngine<br/>função pura]
      REG[RuleSetRegistry<br/>troca atômica] --> ENG
    end
    UC <-->|EXISTS · EVALSHA · SETEX| REDIS[(Redis Cluster)]
    UC -->|síncrono, acks=all| A[[fraud.alerts.v1]]
    UC -.->|assíncrono| D[[fraud.decisions.v1]]
    UC -.->|falha após retries| DLQ1[[fraud.transactions.dlq.v1]]
    RULES[[fraud.rules.v1<br/>compactado]] --> REG
    ADMIN[RulesAdminResource] -->|ManageRuleSetUseCase| RULES
    A --> NOTS[notification-service]
    NOTS -->|timeout · retry · breaker · bulkhead| PUSH[Provedor de push]
    NOTS -.-> DLQ2[[fraud.notifications.dlq.v1]]
    NOTS <--> REDIS2[(Redis: deduplicação e<br/>janela de silêncio)]
```

| Componente | Responsabilidade | Escala por |
| --- | --- | --- |
| `fraud-core` | Domínio, casos de uso e portas, mais adaptadores sem rede (JSON, memória, contratos). Sem framework. Camadas verificadas por ArchUnit: [CLEAN-ARCHITECTURE](CLEAN-ARCHITECTURE.md) | — (biblioteca) |
| `detection-service` | Consumir, enriquecer, avaliar, publicar | Partições do Kafka |
| `notification-service` | Entregar alertas graves ao cliente com resiliência | Volume de alertas (baixo) |
| Redis | Contexto do cliente (janelas, localização, dispositivos, perfil) e idempotência | Shards por hash da conta |
| Kafka | Transporte, ordem por conta, durabilidade, reprocessamento | Partições e brokers |

## Caminho de um evento

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka (transações)
    participant C as Consumidor
    participant S as DetectTransactionService
    participant R as Redis
    participant E as RuleEngine
    participant A as Kafka (alertas)
    K->>C: poll (até 500 eventos)
    C->>C: agrupa por conta; contas diferentes em paralelo
    C->>S: process(tx, recebidoEm)
    S->>R: EXISTS evt:done:{id}
    R-->>S: não processado
    S->>R: EVALSHA enrich.lua (1 ida)
    R-->>S: retrato: janelas, local anterior, dispositivo, perfil
    S->>E: evaluate(regras v_n, tx, retrato)
    E-->>S: score, regras disparadas
    alt score ≥ limite
        S->>A: publica alerta (espera ack)
    end
    S-)K: decisão (assíncrono, fraud.decisions.v1)
    S->>R: SETEX evt:done:{id}
    C->>K: commitSync do lote
```

A marcação de "processado" acontece **depois** de publicar o alerta. Se a instância cair entre os passos 7 e 9, o evento volta, o Redis devolve o mesmo retrato (o passo 4 do Lua) e o alerta sai com o mesmo `alertId`: nenhuma contagem dobrada, nenhum alerta perdido, duplicata eventual absorvida no consumidor.

<a id="orcamento"></a>
## Orçamento de latência

O SLO é **p99 abaixo de 500 ms do recebimento à publicação do alerta**. Premissa declarada: os 500 ms valem até o alerta estar no canal interno; a entrega por push depende de provedor externo e é assíncrona.

| Etapa | Meta p99 | Observação |
| --- | --- | --- |
| Espera no lote (poll até o processamento) | 50 ms | Lotes de até 500; `poll` de 200 ms só quando ocioso |
| Idempotência (EXISTS) | 2 ms | Mesmo AZ |
| Contexto (EVALSHA, 1 ida) | 5 ms | Script lê e escreve ~10 chaves do mesmo slot |
| Avaliação de regras | < 0,1 ms | Medido: p99 de 2 µs |
| Publicação do alerta (acks=all) | 20 ms | Replicação síncrona em 3 AZs |
| Marcação de processado | 2 ms | |
| **Total esperado** | **~80 ms** | Folga de ~6x para picos, GC e rebalance |

Com o Redis fora do ar, o circuit breaker abre após 50 chamadas e as seguintes falham na hora, então o modo degradado não adiciona o timeout (50 ms) a cada evento.

## Dimensionamento (ponto de partida, a confirmar com teste de carga)

| Item | Conta | Valor |
| --- | --- | --- |
| Entrada no pico | 25.000 eventos/s × ~1 KB | ~25 MB/s |
| Partições do tópico de transações | Pico por partição ≤ ~400 eventos/s, e permite até 64 consumidores | 64 |
| Instâncias da detecção | 8 instâncias × 8 consumidores = 64 = partições; cada instância aguenta ~5 mil eventos/s (estimativa) | 8 (N+2 sobre 6) |
| Alertas | 0,1% a 1% dos eventos | 25 a 250/s |
| Decisões (lake) | 1 por evento, ~300 bytes | ~7,5 MB/s |
| Comandos no Redis | ~3 por evento + ~10 dentro do script | ~75 mil/s no pico |

**Memória do Redis**, na média de 8 mil eventos/s:

| Chave | TTL | Quantidade | Tamanho |
| --- | --- | --- | --- |
| Idempotência `evt:done:{id}` | 2 h | ~58 milhões | ~6 GB |
| Retrato `{a:conta}:snap:{id}` | 15 min | ~7 milhões | ~2 GB |
| Histórico 1 h, localização, dispositivos, perfil | 1 h a 180 dias | por conta ativa | depende da base; estimar com dados reais |

Os TTLs são um trade-off explícito: idempotência por 24 h custaria ~70 GB. Reentregas por queda ou rebalance acontecem em minutos; reenvios mais antigos são absorvidos pelo `alertId` determinístico ([D07](DECISOES.md#d07)).

**Redis Cluster**: todas as chaves de uma conta usam a hash tag `{a:<conta>}`, então caem no mesmo slot e o script Lua roda atômico num único shard. A carga se espalha pelos shards pelo hash da conta.

## Modelo de dados no Redis

| Chave | Tipo | Conteúdo |
| --- | --- | --- |
| `{a:C}:tx` | ZSET | Transações da última hora: score = epoch ms, membro = `evento:valor` |
| `{a:C}:loc` | HASH | Última localização: `lat`, `lon`, `ts` |
| `{a:C}:dev` | SET | Dispositivos já vistos (TTL 180 dias) |
| `{a:C}:profile` | HASH | `avgTicketCents`, `homeCountry` (vem da base de clientes por CDC) |
| `{a:C}:snap:{evento}` | STRING | Retrato JSON da primeira avaliação do evento |
| `evt:done:{evento}` | STRING | Evento processado por completo |

## Tópicos

| Tópico | Partições (prod) | Retenção | Chave | Uso |
| --- | --- | --- | --- | --- |
| `fraud.transactions.v1` | 64 | 7 dias | conta | Entrada |
| `fraud.alerts.v1` | 12 | 30 dias | conta | Canal interno de alertas |
| `fraud.decisions.v1` | 24 | 7 dias (lake guarda o histórico) | conta | Auditoria e analytics |
| `fraud.rules.v1` | 1, compactado | infinita | `ruleset` | Distribuição de regras |
| `fraud.*.dlq.v1` | 3 | 30 dias | original | Falhas para análise |

Produção: fator de replicação 3, `min.insync.replicas=2`, brokers em 3 zonas.

## Modos de falha

| O que falha | Efeito | Comportamento do motor |
| --- | --- | --- |
| Redis indisponível | Sem contexto do cliente | Modo degradado: regras sem estado seguem; as com estado ficam indeterminadas e não geram falso positivo; alerta marcado `degraded=true`; métrica e alerta operacional. Health continua UP |
| Redis lento | Latência sobe | Timeout de 50 ms + circuit breaker; vira modo degradado em vez de estourar o SLO |
| Broker não confirma o alerta | Alerta não publicado | Retry com backoff; esgotado, o evento vai para a DLQ; o lote só é confirmado depois |
| JSON inválido na entrada | Mensagem envenenada | Direto para a DLQ, sem travar a partição |
| Regra com defeito em produção | Exceção na avaliação | A regra vira indeterminada naquele evento; as outras seguem; métrica |
| Conjunto de regras inválido | — | Recusado na validação; a versão anterior continua |
| Provedor de push fora | Cliente não é avisado | Alertas internos seguem normais; breaker abre; notificação vai para a DLQ e é reprocessada |
| Instância cai no meio do lote | Lote não confirmado | Kafka reentrega; idempotência garante o mesmo resultado |
| Pico acima da capacidade | Lag cresce | Kafka absorve (backpressure); alerta de lag; escala até o nº de partições |

## Tecnologias

| Tecnologia | Por quê (detalhes em [DECISOES](DECISOES.md)) |
| --- | --- |
| Java 21 + Quarkus | Stack do time; virtual threads; startup rápido; opção de imagem nativa |
| Kafka (MSK em produção) | Volume, ordem por chave, reprocessamento, tópico compactado para regras |
| Redis (ElastiCache em produção) | Contexto em submilissegundos, operação atômica com Lua |
| Micrometer + Prometheus | Métricas; o mesmo formato é aceito por Datadog e Dynatrace |
| OpenTelemetry | Traces que atravessam o Kafka pelo header `traceparent` |
| SmallRye Fault Tolerance | Circuit breaker, retry, timeout e bulkhead declarativos |
