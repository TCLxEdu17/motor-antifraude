# Operação (SRE)

## SLOs

| SLO | Meta | Medida |
| --- | --- | --- |
| Latência de detecção | p99 < 500 ms | `fraud_detection_latency` (do timestamp do Kafka ao alerta confirmado) |
| Disponibilidade da detecção | 99,95% dos eventos com decisão em até 5 min | Lag do consumidor + reconciliação |
| Perda de eventos | Zero | Reconciliação entrada × decisões |
| Alertas duplicados | Zero por `alertId` | Consumidores de alerta |

## Sinais

**Técnicos (golden signals):** vazão (`fraud_events_total`), latência (`fraud_detection_latency`), erros (`fraud_dlq_total`, `fraud_event_retries_total`), saturação (lag do Kafka, pool do Redis, CPU).

**De negócio:** alertas por gravidade (`fraud_alerts_total`), disparos por regra ativa e sombra (`fraud_rule_hits_total`), modo degradado (`fraud_degraded_total`), notificações por resultado (`fraud_notifications_total`), versão das regras por instância (`fraud_ruleset_version`).

O painel `infra/grafana/dashboards/motor-antifraude.json` tem esses 9 painéis. Em produção, as mesmas métricas vão para o Datadog ou o Dynatrace, e o trace (`traceparent` no header do Kafka) liga origem, detecção e notificação.

## Alertas e runbooks

| Alerta | Severidade | Runbook |
| --- | --- | --- |
| `LatenciaAcimaDoSLO` | page | [latência](#latencia-acima-do-slo) |
| `QuedaDeThroughput` | page | [throughput](#queda-de-throughput) |
| `LagDoConsumidorCrescendo` | page | [throughput](#queda-de-throughput) |
| `PicoDeAlertasPorRegra` | page | [falsos positivos](#pico-de-falsos-positivos) |
| `ModoDegradado` | ticket | [dependência](#dependencia-indisponivel) |
| `MensagensNaDLQ` | ticket | [DLQ](#mensagens-na-dlq) |
| `VersoesDeRegraDivergentes` | ticket | [versões](#versoes-de-regra-divergentes) |

<a id="pico-de-falsos-positivos"></a>
### Pico de falsos positivos

**Sintoma:** uma regra dispara 3x acima do normal; atendimento recebe reclamação de pushes.

1. No painel "disparos por regra", identificar a regra. Conferir se a subida coincide com uma versão nova de regras (`fraud_ruleset_version`).
2. **Conter em segundos, sem deploy:** `POST /admin/rules/{id}/mode?mode=SHADOW` (continua medindo) ou `DISABLED`.
3. Se o pico for geral (todas as regras), suspeitar do contexto: perfil desatualizado (CDC parado) ou campo da transação mudando de formato. Voltar para a versão anterior de regras publicando-a com número de versão novo.
4. Investigar com as decisões do lake (`fraud.decisions.v1`): quais contas, canais, valores.
5. Corrigir a regra, deixar em sombra e promover só com dado.

<a id="queda-de-throughput"></a>
### Queda de throughput / lag crescendo

**Sintoma:** eventos/s abaixo do normal ou lag subindo.

1. **A entrada caiu ou o consumo caiu?** Comparar a taxa de produção no tópico com `fraud_events_total`. Se a entrada caiu, o problema está na origem: avisar o time dono.
2. Consumo caiu: ver latência do Redis e do Kafka (dependência lenta é a causa mais comum). Ver `fraud_event_retries_total`.
3. Lag concentrado em uma partição: partição quente (conta muito ativa) ou consumidor travado. O liveness reinicia consumidor parado.
4. Consumo saudável mas insuficiente: escalar instâncias (até 64 consumidores, o número de partições).
5. Depois de recuperar, acompanhar o lag voltar a zero; a latência dos eventos represados aparece alta no histograma, o que é esperado.

<a id="latencia-acima-do-slo"></a>
### Latência acima do SLO

1. Lag alto? Seguir [throughput](#queda-de-throughput): é fila, não processamento.
2. Sem lag: olhar no trace qual etapa cresceu (Redis, publicação no Kafka).
3. Pausas de GC (ZGC deve mantê-las abaixo de 1 ms) e CPU throttling do contêiner.
4. Rebalances frequentes (deploy, instâncias reiniciando) também causam picos.

<a id="dependencia-indisponivel"></a>
### Dependência indisponível (modo degradado)

**Redis fora:** a detecção segue com as regras sem estado; alertas saem com `degraded=true`; o circuit breaker evita pagar timeout por evento.
1. Acionar o time de plataforma (failover do ElastiCache).
2. Ao voltar, o breaker fecha sozinho (meio-aberto com 3 tentativas).
3. Registrar o período: os eventos estão no Kafka e podem ser reavaliados (evolução: job de reprocessamento).

**Provedor de push fora:** detecção não é afetada. O breaker da notificação abre; mensagens vão para a DLQ. Ao voltar: `POST /admin/notifications/dlq/redrive` (sem duplicar, pela chave de idempotência).

**Kafka fora:** nada é perdido na origem se os produtores tiverem retry; a detecção para e retoma do último offset confirmado.

<a id="mensagens-na-dlq"></a>
### Mensagens na DLQ

1. Ler o motivo no header da mensagem (`dlq-reason`).
2. **Evento inválido:** problema de contrato com a origem; não reprocessar sem corrigir.
3. **Falha transitória:** depois de corrigir a causa, reprocessar.
4. DLQ nunca fica com mensagem sem dono: o alerta só fecha quando zera.

<a id="versoes-de-regra-divergentes"></a>
### Versões de regra divergentes

1. Ver quais instâncias estão atrás (`fraud_ruleset_version` por pod).
2. Ver `fraud_ruleset_updates_total{result="invalid"}`: a instância pode ter recusado o conjunto.
3. Ver se o consumidor do tópico de regras está vivo nos logs; reiniciar a instância relê o tópico compactado do início.
