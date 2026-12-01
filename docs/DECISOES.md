# Decisões técnicas e trade-offs

Cada decisão tem o porquê, as alternativas que considerei, o que se perde com ela e em que situação eu mudaria. A regra geral foi: **simples no caminho quente, explícito nas falhas, nada perdido**.

## Resumo

| # | Decisão | Ganha | Perde |
| --- | --- | --- | --- |
| [D01](#d01) | Kafka como entrada | Volume, ordem por chave, reprocessamento | Operação mais complexa que uma fila simples |
| [D02](#d02) | Particionar por conta | Ordem e estado por cliente | Conta muito ativa vira partição quente |
| [D03](#d03) | kafka-clients + executor ordenado por chave | Paralelismo alto mantendo ordem; controle do commit | Mais código próprio que um framework reativo |
| [D04](#d04) | Estado externo no Redis, não no stream processor | Simples de operar; instâncias sem estado | Uma ida à rede por evento |
| [D05](#d05) | Redis para o contexto | Submilissegundos, atômico | Memória cara; durabilidade menor que um banco |
| [D06](#d06) | Script Lua (1 ida, atômico) | Latência e consistência | Lógica no Redis é mais difícil de testar e versionar |
| [D07](#d07) | Idempotência em camadas, at-least-once | Nenhum evento perdido, nenhum alerta duplicado | Mais peças que exactly-once "de prateleira" |
| [D08](#d08) | DSL própria e fechada em JSON | Segura, rápida, validável, explicável | Menos expressiva que uma linguagem geral |
| [D09](#d09) | Regras distribuídas por tópico compactado | Todas as instâncias na mesma versão, em segundos | Mais um tópico para cuidar |
| [D10](#d10) | Lógica de três valores e modo degradado | Não para nem inventa falso positivo | Pode deixar passar fraude enquanto degradado |
| [D11](#d11) | Score aditivo com pesos | Simples, explicável, combinável | Não captura interações não lineares (ML faria) |
| [D12](#d12) | Modo sombra e kill switch | Regra nova sem risco; resposta a incidente em segundos | Disciplina de processo |
| [D13](#d13) | Notificação em serviço separado | Provedor externo não afeta a detecção | Mais um serviço |
| [D14](#d14) | Janela de silêncio por conta | Cliente não recebe 8 pushes por uma rajada | O 2º alerta grave em 10 min não vira push |
| [D15](#d15) | Seguir avaliando quando algo cai (fail-open) | Disponibilidade | Avaliação parcial durante a falha |
| [D16](#d16) | Registrar todas as decisões | Auditoria, falso positivo, backtesting | +7,5 MB/s de tráfego |
| [D17](#d17) | Redis fora não derruba o health | Degradação não vira indisponibilidade | Precisa de alerta próprio para o modo degradado |
| [D18](#d18) | Valor em centavos (`long`) | Exato e rápido | Moeda sem centavos precisa de cuidado |
| [D19](#d19) | Clean Architecture, com a regra verificada por ArchUnit | Testável, portável, e a arquitetura não degrada em silêncio | Mais tipos (portas, DTOs, fiação) |
| [D20](#d20) | Virtual threads + semáforo | Concorrência alta com código bloqueante simples | Cuidado com pinning e limites de conexão |
| [D21](#d21) | Métricas sem alta cardinalidade; trace pelo header | Custo controlado; trace ponta a ponta | Detalhe por evento só no trace e no log |
| [D22](#d22) | Quarkus | Stack conhecida, nativo, startup rápido | — (Spring Boot também atenderia) |
| [D23](#d23) | TTLs de deduplicação curtos (2 h / 15 min) | ~8 GB em vez de ~70 GB de Redis | Reenvio muito tardio depende do `alertId` |
| [D24](#d24) | Latência medida pelo timestamp do Kafka | Simples, sem campo extra | Depende do relógio do produtor |
| [D25](#d25) | JSON no case; Avro + Schema Registry em produção | Simples para o case | Sem contrato forte de esquema no case |
| [D26](#d26) | Contrato no fio separado do domínio | Cada um evolui no seu ritmo | Código de mapeamento |
| [D27](#d27) | Política de falha em decoradores | Caso de uso só orquestra | Não trocável de fora |

---

<a id="d01"></a>
### D01 · Kafka como entrada

- **Decisão:** os serviços de origem publicam as transações num tópico Kafka; o motor consome.
- **Por quê:** 25 mil eventos/s exigem particionamento e consumo paralelo. O Kafka garante ordem por chave, guarda os eventos por dias (permite reprocessar depois de um bug) e desacopla quem produz de quem consome: se a detecção ficar lenta, o lag cresce, mas nada se perde (backpressure).
- **Alternativas:** SQS (sem ordem por chave fora do FIFO, e FIFO tem limite de vazão); Kinesis (atenderia, com limites por shard e menos ferramentas de ecossistema); API REST síncrona (acopla a origem à disponibilidade do motor).
- **Trade-off:** cluster para operar (no AWS, MSK reduz isso); latência de alguns milissegundos a mais que uma chamada direta.
- **Quando mudaria:** se a organização padronizar Kinesis, o adaptador de entrada muda; o núcleo não.

<a id="d02"></a>
### D02 · Particionar por conta

- **Decisão:** chave da mensagem = `accountId`.
- **Por quê:** as regras com estado (velocidade, deslocamento, dispositivo) são por cliente. Com a mesma chave, as transações de uma conta chegam em ordem na mesma partição e são processadas por um consumidor só. Sem isso, duas instâncias poderiam processar compras da mesma conta ao mesmo tempo e contar errado.
- **Alternativas:** por cartão (um cliente com vários cartões teria o estado espalhado); sem chave (sem ordem).
- **Trade-off:** uma conta extremamente ativa (ex.: conta de empresa) concentra carga numa partição. Mitigação: monitorar partição quente; se necessário, chave composta para contas PJ de altíssimo volume.
- **Quando mudaria:** se regras precisarem de estado por outra entidade (ex.: por estabelecimento), esse estado vai para outro fluxo com outra chave.

<a id="d03"></a>
### D03 · kafka-clients direto, com executor ordenado por chave

- **Decisão:** cada thread tem um `KafkaConsumer`; cada lote é agrupado por conta; contas diferentes rodam em paralelo em virtual threads; dentro da conta, em ordem; o offset só é confirmado ao fim do lote.
- **Por quê:** processar um evento por vez por partição limita a vazão à latência do Redis (~1 ms → ~1 mil eventos/s por partição). Paralelizar por conta dentro do lote multiplica isso sem quebrar a ordem que as regras precisam. E o commit manual depois do lote é o que garante at-least-once.
- **Alternativas:** SmallRye Reactive Messaging (ótimo para fluxos simples, mas o controle de ordem por chave com concorrência é menos explícito); Kafka Streams (tem estado local e ordem, mas muda o modelo de operação, ver D04); Confluent Parallel Consumer (faz exatamente isso, é a evolução natural se o time aceitar a dependência).
- **Trade-off:** código próprio de concorrência (pequeno e testado: `KeyOrderedBatchExecutor`). Um lote lento atrasa o commit do lote inteiro.
- **Quando mudaria:** se o time já usa Parallel Consumer ou Kafka Streams em produção, adotaria o padrão da casa.

<a id="d04"></a>
### D04 · Estado no Redis, e não dentro de um stream processor

- **Decisão:** o contexto do cliente fica num Redis externo; as instâncias da detecção não guardam estado.
- **Por quê:** instâncias sem estado escalam, reiniciam e fazem deploy sem migrar estado. Com Kafka Streams ou Flink, o estado fica local (RocksDB) e é reconstruído do changelog em cada rebalance, o que pode levar minutos com bilhões de chaves; isso pesa no SLO de 500 ms durante deploys.
- **Alternativas:** Kafka Streams (estado local, janelas prontas, sem ida à rede); Flink (o mais poderoso para janelas e CEP, mas é outra plataforma para operar).
- **Trade-off:** uma ida ao Redis por evento (~1 ms) e o Redis vira dependência do caminho quente, por isso o modo degradado (D10).
- **Quando mudaria:** se surgirem regras de janela complexas (sequências, CEP) ou se o volume crescer uma ordem de grandeza, Flink passa a valer o custo.

<a id="d05"></a>
### D05 · Redis para o contexto

- **Decisão:** Redis (ElastiCache em cluster) com estruturas nativas: ZSET para janelas de tempo, HASH para localização e perfil, SET para dispositivos.
- **Por quê:** operações em submilissegundos, estruturas que resolvem janela deslizante sem código, e scripts Lua atômicos.
- **Alternativas:** DynamoDB (durável e gerenciado, mas ~5–10 ms por operação e sem janela nativa; caberia no orçamento, com menos folga); Cassandra/ScyllaDB (bom para muito volume, mais operação); cache local na instância (rápido, mas cada instância veria um pedaço do histórico).
- **Trade-off:** memória é cara e o Redis é menos durável que um banco. Mitigação: AOF a cada segundo e réplica; se o Redis perder dados, o efeito é contexto incompleto por até 1 hora (as janelas se recompõem sozinhas), não perda de evento.
- **Quando mudaria:** se o contexto precisar de meses de histórico (ex.: comportamento de 90 dias), esse pedaço vai para um feature store com camada offline, e o Redis fica com a parte "quente".

<a id="d06"></a>
### D06 · Um script Lua por evento

- **Decisão:** `enrich.lua` faz numa única chamada: verifica se o evento já foi visto, lê o contexto anterior, registra a transação, calcula as janelas e guarda o retrato.
- **Por quê:** fazer isso em 6 a 10 comandos separados custaria 6 a 10 idas à rede e abriria condição de corrida entre ler e escrever. O Lua roda atômico no servidor.
- **Alternativas:** pipeline (resolve as idas, mas não a atomicidade); MULTI/EXEC (atômico, mas não permite ler e decidir no meio); RedisTimeSeries/módulos (dependência a mais).
- **Trade-off:** lógica dentro do Redis é mais difícil de testar e versionar. Mitigação: teste de contrato do script contra um Redis real (`scripts/test-lua.sh`) e teste do parser Java com as saídas reais. Scripts longos bloqueiam o Redis: este é O(transações da conta na última hora).
- **Quando mudaria:** se o script crescer muito, separaria em funções Redis 7 (`FUNCTION`), que são versionadas no servidor.

<a id="d07"></a>
### D07 · Idempotência em camadas, com at-least-once

- **Decisão:** entrega at-least-once (commit depois do lote) e cinco proteções contra duplicata:
  1. evento marcado como processado **depois** de publicar o alerta, nunca antes;
  2. retrato de contexto idempotente por evento (reentrega não conta a compra duas vezes);
  3. `alertId` determinístico (`alr-` + `eventId`), para o consumidor descartar duplicata sem consulta;
  4. produtor Kafka idempotente (`enable.idempotence`, `acks=all`);
  5. push com `Idempotency-Key` e registro de enviados.
- **Por quê:** exactly-once real não existe de ponta a ponta quando há sistemas fora do Kafka (Redis, provedor de push). O que se garante é o **efeito** de uma vez só.
- **Alternativas:** transações do Kafka (consume-transform-produce): atômico para offsets e alertas, mas não cobre o Redis, exige `read_committed` em todos os consumidores e adiciona latência de commit por lote; marcar como processado **antes** de avaliar: perderia o evento se a instância caísse no meio.
- **Trade-off:** mais peças. E um caso raro: cair depois de publicar e antes de marcar gera o mesmo alerta duas vezes no tópico, absorvido pelo `alertId`.
- **Quando mudaria:** se um consumidor de alertas não conseguir deduplicar, adotaria transações do Kafka para o par alerta + offset.

<a id="d08"></a>
### D08 · Regras como dados, numa DSL própria e fechada

- **Decisão:** regras em JSON, com um conjunto fechado de condições (`amount`, `country`, `txCount`, `travelSpeedKmh`, `newDevice`, `all`, `any`, `not`...), traduzidas para uma árvore de objetos uma vez, na carga.
- **Por quê:** o requisito é regra nova sem redeploy. Uma DSL fechada não executa código arbitrário (segurança), é validada antes de entrar (um erro aponta o caminho: `$.rules[0].when.all[1].txCount.window`), avalia em microssegundos e é explicável (cada alerta diz quais regras dispararam).
- **Alternativas:** Drools (poderoso, mas pesado e com curva alta); CEL ou JsonLogic (expressões prontas; boa evolução se a DSL ficar pequena); scripts Groovy/JavaScript (flexíveis, mas executam código vindo de configuração: risco de segurança e de desempenho); regras em código (exige deploy).
- **Trade-off:** uma condição nova (ex.: "MCC de risco nos últimos 30 dias") exige código e deploy. É proposital: o que a regra **combina** muda sem deploy; o que ela **sabe medir** muda com revisão de código.
- **Quando mudaria:** se analistas precisarem de expressões livres, adotaria CEL dentro da mesma estrutura (CEL não tem laços nem efeitos colaterais).

<a id="d09"></a>
### D09 · Distribuição das regras por tópico compactado

- **Decisão:** o admin valida e publica no `fraud.rules.v1` (compactado, 1 partição); cada instância lê o tópico inteiro e troca a versão de forma atômica; versão menor ou igual é ignorada.
- **Por quê:** todas as instâncias recebem a mesma versão em segundos, inclusive as que sobem depois (o tópico compactado guarda a última). A troca é atômica (`AtomicReference`), então nenhum evento é avaliado com metade de uma versão.
- **Alternativas:** AWS AppConfig (bom, com rollout gradual nativo; seria minha escolha num ambiente que já o use); banco + polling (atraso e carga no banco); arquivo + redeploy (não atende o requisito).
- **Trade-off:** durante alguns segundos, instâncias diferentes podem estar em versões diferentes. Há métrica da versão por instância e alerta se divergirem por mais de 5 minutos. A decisão registra a versão usada.
- **Quando mudaria:** para rollout gradual de regra (5% das contas primeiro), o modo sombra já cobre a maior parte; um rollout por percentual entraria como campo da regra.

<a id="d10"></a>
### D10 · Lógica de três valores e modo degradado

- **Decisão:** cada condição responde verdadeiro, falso ou **indeterminado**. Sem o Redis, as regras com estado ficam indeterminadas, as sem estado seguem, e o alerta sai marcado `degraded=true`.
- **Por quê:** o requisito 4 pede que o sistema continue funcionando com serviço auxiliar fora. Tratar "não sei" como "falso" esconderia a degradação; tratar como "verdadeiro" geraria uma avalanche de falsos positivos. Indeterminado é honesto, e fica registrado.
- **Alternativas:** falhar o evento e tentar depois (atraso de horas na detecção); parar o consumo (indisponibilidade total).
- **Trade-off:** durante a falha, fraudes que só as regras com estado pegariam passam. Mitigação: alerta operacional imediato e, como evolução, reprocessar os eventos do período depois que o Redis voltar (os eventos estão no Kafka).
- **Quando mudaria:** se o motor passar a bloquear transações (síncrono), a política de falha vira decisão de negócio por produto (ver D15).

<a id="d11"></a>
### D11 · Score aditivo com pesos

- **Decisão:** score = soma dos pesos das regras ativas que dispararam, limitada a 100. Alerta a partir de 50; grave a partir de 80 (configurável no próprio conjunto de regras).
- **Por quê:** simples de explicar ao analista e ao cliente, permite que sinais fracos somados virem alerta, e os limites mudam sem deploy.
- **Alternativas:** primeira regra que dispara (perde a combinação de sinais); modelo de ML (melhor discriminação, mas exige dados rotulados, MLOps e explicabilidade).
- **Trade-off:** não captura interações complexas entre variáveis.
- **Quando mudaria:** o score de um modelo de ML entraria como mais um sinal (uma condição `modelScore`), servido por um endpoint com timeout e caindo para indeterminado se falhar. Regras e modelo convivem.

<a id="d12"></a>
### D12 · Modo sombra e kill switch por regra

- **Decisão:** toda regra tem modo `ACTIVE`, `SHADOW` ou `DISABLED`. Regra sem modo entra em `SHADOW` por padrão. Um endpoint muda só o modo de uma regra e publica uma versão nova.
- **Por quê:** uma regra nova pode disparar para milhares de clientes. Em sombra, ela é avaliada e medida (métrica `fraud_rule_hits_total{mode="shadow"}`) sem gerar alerta. E, num pico de falso positivo, desligar a regra culpada em segundos é a primeira resposta do runbook.
- **Trade-off:** depende de disciplina: promover de sombra para ativa com base em dado, não em achismo.

<a id="d13"></a>
### D13 · Notificação em serviço separado (bulkhead)

- **Decisão:** a detecção publica o alerta e segue; um serviço separado entrega o push, com timeout (800 ms), retry com jitter (2x), circuit breaker, bulkhead (20 chamadas simultâneas), DLQ e reprocessamento.
- **Por quê:** o provedor externo é a dependência mais instável e a mais lenta. Se ele estiver no mesmo processo, uma lentidão dele consome as threads da detecção e estoura o SLO. Separado, ele pode cair inteiro sem afetar os alertas internos.
- **Trade-off:** mais um deploy e mais um consumidor.

<a id="d14"></a>
### D14 · Janela de silêncio por conta para o cliente

- **Decisão:** depois de um push, a mesma conta não recebe outro por 10 minutos. Os alertas internos continuam todos.
- **Por quê:** uma rajada de 8 compras gera vários alertas. Para a equipe antifraude, cada transação importa; para o cliente, 8 pushes iguais são ruído e geram desconfiança.
- **Trade-off:** um segundo evento grave e diferente nesses 10 minutos não vira push. Evolução: agregar em "incidente" e atualizar o push existente.

<a id="d15"></a>
### D15 · Seguir avaliando quando algo cai (fail-open)

- **Decisão:** dependência auxiliar fora → o motor continua com o que tem, sem perder evento.
- **Por quê:** o motor gera alertas; ele não bloqueia a transação. Parar a detecção inteira por causa de uma dependência é pior do que avaliar parcialmente.
- **Trade-off:** avaliação parcial durante a falha, visível em métrica e no próprio alerta.
- **Quando mudaria:** se o motor estiver no caminho da autorização (bloqueio síncrono), a decisão de "aprovar sem análise" ou "negar por segurança" é de negócio e depende do produto e do valor. Aí cada fluxo teria sua política.

<a id="d16"></a>
### D16 · Registrar a decisão de todos os eventos

- **Decisão:** cada avaliação vai para `fraud.decisions.v1` (assíncrono, sem dado pessoal), que alimenta o lake.
- **Por quê:** sem isso não dá para medir falso positivo, fazer backtesting de uma regra nova sobre o passado, nem explicar uma decisão contestada.
- **Trade-off:** dobra o número de mensagens produzidas (~7,5 MB/s no pico). Se a publicação falhar, conta em métrica e a detecção segue.

<a id="d17"></a>
### D17 · Redis fora não derruba o health

- **Decisão:** o readiness reporta o Redis como dado (`redis: down (modo degradado)`), mas continua UP.
- **Por quê:** se o readiness caísse, o orquestrador tiraria todas as instâncias de serviço ao mesmo tempo, transformando uma degradação em indisponibilidade total. O liveness olha só o que reiniciar resolve: consumidores travados.
- **Trade-off:** o modo degradado precisa de alerta próprio (existe: `ModoDegradado`).

<a id="d18"></a>
### D18 · Valor em centavos

- **Decisão:** `amountCents` como `long`.
- **Por quê:** dinheiro em `double` gera erro de arredondamento; `BigDecimal` é exato, mas mais lento e verboso no caminho quente. Centavos em `long` são exatos e rápidos.
- **Trade-off:** moedas com outra quantidade de casas decimais exigiriam um campo de escala.

<a id="d19"></a>
### D19 · Clean Architecture, com a regra verificada por teste

- **Decisão:** três camadas (`domain`, `application`, `infrastructure`/adaptadores) com dependência só para dentro. Casos de uso são interfaces (`port.in`) e dependem de portas (`port.out`). Kafka, Redis, Jackson e Quarkus ficam nos adaptadores. A regra roda como teste ArchUnit no `mvn verify`.
- **Por quê:** o motor de regras e os casos de uso são o valor do sistema; foram testados sem subir infraestrutura (59 testes do núcleo em menos de 1 segundo), e trocar uma tecnologia é escrever um adaptador. Verificar por teste evita o desgaste silencioso: ao ligar a regra, ela já achou duas violações que a revisão manual não tinha visto.
- **Alternativas:** três módulos Maven (força a regra no compilador, mas triplica `pom.xml` e fiação); camadas só por convenção (barato, mas ninguém impede o desvio).
- **Trade-off:** mais tipos (interfaces de porta, DTOs de contrato, mapeamentos) e uma classe de fiação por serviço. Detalhes em [CLEAN-ARCHITECTURE](CLEAN-ARCHITECTURE.md).

<a id="d26"></a>
### D26 · Contrato no fio separado do modelo de domínio

- **Decisão:** os adaptadores trocam mensagens por DTOs (`TransactionMessage`, `AlertMessage`) e os convertem de e para o domínio.
- **Por quê:** o formato do tópico evolui por regras de compatibilidade (campo novo, nome antigo), e o domínio evolui por regras de negócio. Se forem o mesmo tipo, mudar um quebra o outro. A conversão ainda passa pelas invariantes do domínio: mensagem malformada é recusada e vai para a DLQ.
- **Trade-off:** código de mapeamento (coberto por teste de ida e volta).

<a id="d27"></a>
### D27 · Política de falha em decoradores das portas

- **Decisão:** "na dúvida, processa" (idempotência) e "sem contexto, avalia em modo degradado" (features) são decoradores `FailOpen*`, e o caso de uso só orquestra.
- **Por quê:** responsabilidade única: a política de falha fica num lugar só, testável, e o fluxo do caso de uso se lê de ponta a ponta sem `try/catch`.
- **Trade-off:** os decoradores são montados no construtor do serviço, então a política não é trocável de fora. É proposital: ninguém monta o serviço sem ela.

<a id="d20"></a>
### D20 · Virtual threads com semáforo

- **Decisão:** o paralelismo por conta usa virtual threads, limitado por um semáforo (64 contas simultâneas por consumidor).
- **Por quê:** o processamento é bloqueante (Redis, Kafka). Virtual threads permitem milhares de tarefas bloqueantes sem o custo de threads de sistema e com código sequencial legível. O semáforo é o bulkhead: impede abrir mais chamadas ao Redis do que o pool de conexões aguenta.
- **Alternativas:** pool de threads fixo (funciona, com mais ajuste fino); programação reativa (eficiente, mas código mais difícil de ler e depurar).
- **Trade-off:** atenção a *pinning* (blocos `synchronized` longos com I/O dentro prendem a thread de sistema). O código do caminho quente não faz I/O dentro de `synchronized`.

<a id="d21"></a>
### D21 · Métricas com cardinalidade controlada; trace pelo header do Kafka

- **Decisão:** tags de métrica só com valores de baixa cardinalidade (resultado, gravidade, ID da regra). ID de evento e de conta vão no trace e no log. O contexto de trace viaja no header `traceparent`.
- **Por quê:** cada valor distinto de tag vira uma série nova; um ID por evento derrubaria o Prometheus e, no Datadog ou Dynatrace, vira custo. E com o `traceparent` no header, um alerta pode ser seguido da origem à notificação num trace só.
- **Trade-off:** investigar um evento específico exige ir ao trace ou ao log, não ao painel.

<a id="d22"></a>
### D22 · Quarkus

- **Decisão:** Quarkus nos serviços.
- **Por quê:** startup rápido e baixo consumo (bom para escalar rápido no pico), opção de imagem nativa, extensões maduras para Micrometer, OpenTelemetry e Fault Tolerance. É a stack que eu uso no dia a dia.
- **Alternativa:** Spring Boot atenderia igualmente; como o núcleo é sem framework, a troca afetaria só os adaptadores.

<a id="d23"></a>
### D23 · TTLs de deduplicação

- **Decisão:** evento processado lembrado por 2 h; retrato de contexto por 15 min.
- **Por quê:** a conta de memória (ver [ARQUITETURA](ARQUITETURA.md)): 24 h custariam ~70 GB de Redis na média. Reentregas por queda ou rebalance acontecem em segundos ou minutos.
- **Trade-off:** um reenvio do mesmo evento depois de 2 h é reavaliado. O alerta resultante tem o mesmo `alertId` e é deduplicado no consumidor. Evolução: filtro de Bloom para janelas longas com pouca memória.

<a id="d24"></a>
### D24 · Latência medida a partir do timestamp do registro Kafka

- **Decisão:** "recebido em" = timestamp do registro no Kafka.
- **Por quê:** é o momento em que o evento entra na plataforma, sem campo extra.
- **Trade-off:** com `CreateTime`, depende do relógio do produtor. Em produção, configuraria o tópico com `LogAppendTime` (carimbo do broker) para o SLO não depender de relógio alheio.

<a id="d25"></a>
### D25 · JSON no case; Avro ou Protobuf com Schema Registry em produção

- **Decisão:** JSON nos tópicos do case.
- **Por quê:** simples de inspecionar na demonstração.
- **Trade-off:** sem contrato forte; um produtor pode mudar um campo e quebrar o consumidor. Em produção: Avro ou Protobuf com Schema Registry, compatibilidade *backward*, e o sufixo `.v1` no tópico para versões incompatíveis.
