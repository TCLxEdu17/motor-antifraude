# Perguntas prováveis da banca

Respostas curtas, para servir de base. Em pergunta difícil, a estrutura que funciona é: **"depende de X; assumindo Y, eu faria Z; e validaria assim"**.

## Visão geral e escopo

**1. Resuma a solução em 30 segundos.**
> Kafka particionado por conta recebe as transações. O detection-service processa cada lote em paralelo por conta, busca o contexto do cliente no Redis numa única ida, avalia regras configuráveis e publica o alerta. Um serviço separado notifica o cliente. Regras mudam sem deploy, nada se perde quando uma dependência cai, e cada alerta é gerado uma vez só.

**2. Quais premissas você assumiu?**
> Três principais: o motor gera alertas e não bloqueia a transação; os 500 ms valem até o alerta estar no canal interno, não até o push chegar no celular; e os dados sensíveis já chegam tokenizados.

**3. O que você deixou de fora, e por quê?**
> Interface de regras para analistas, modelo de ML, reprocessamento automático do período degradado, multi-região e testes de integração com Testcontainers. Priorizei o caminho quente, a idempotência e a resiliência, que são o núcleo dos requisitos. Está tudo em LIMITACOES.

**4. Por que dois serviços e não um?**
> Detecção e notificação têm perfis opostos: uma é alto volume e baixa latência; a outra é baixo volume e depende de um provedor externo instável. Separadas, o provedor pode cair inteiro sem afetar a geração de alertas. É um bulkhead.

**5. Por que não microsserviços para cada regra?**
> Regra é dado, não serviço. Avaliar 9 regras custa 2 microssegundos em memória; separar em serviços colocaria rede entre elas e multiplicaria a latência.

## Kafka e ingestão

**6. Por que Kafka e não SQS ou Kinesis?**
> Ordem por chave, volume, retenção para reprocessar e tópico compactado para as regras. SQS não garante ordem por chave fora do FIFO, que tem limite de vazão. Kinesis atenderia; a troca seria só no adaptador.

**7. Por que a chave é a conta?**
> As regras com estado são por cliente. Mesma chave, mesma partição, mesma ordem, um consumidor só. Sem isso, duas instâncias contariam a velocidade da mesma conta ao mesmo tempo.

**8. Como você chegou em 64 partições?**
> Pico de 25 mil por segundo dividido por 64 dá ~400 por partição, folgado. E 64 é o teto de consumidores paralelos, então dá espaço para crescer. O número final sai do teste de carga, e aumentar partições depois muda o mapeamento de chaves, por isso começo com folga.

**9. E se uma conta for muito ativa e virar partição quente?**
> Monitoro lag por partição. Se for conta PJ de altíssimo volume, separo esse fluxo ou uso uma chave composta só para ela. O paralelismo por conta dentro do lote também ajuda, porque as outras contas da partição seguem em paralelo.

**10. O que é o "executor ordenado por chave"?**
> Cada lote do Kafka é agrupado por conta. Contas diferentes rodam em paralelo em virtual threads; dentro da mesma conta, em ordem. Assim tenho a vazão do paralelismo sem quebrar a ordem que as regras precisam.

**11. Quando o offset é confirmado?**
> Só depois de todo o lote terminar, inclusive o envio de falhas para a DLQ. Se a instância cair, o lote volta inteiro. Isso é at-least-once.

**12. O que acontece num rebalance no meio do lote?**
> Como o commit é síncrono ao fim de cada lote, o lote em andamento não é confirmado e é entregue de novo a quem assumir a partição. A idempotência faz o resultado ser o mesmo. Uso o assignor cooperativo-sticky para reduzir movimentação de partições.

**13. Por que não usou SmallRye Reactive Messaging, que é o padrão do Quarkus?**
> Precisava de controle explícito de três coisas: commit manual do lote, paralelismo por chave e tamanho do lote. Com o kafka-clients direto isso é explícito e testável. A evolução natural seria o Confluent Parallel Consumer, que faz exatamente isso.

**14. E mensagem com JSON inválido?**
> Vai direto para a DLQ, com o motivo no header, sem travar a partição. Mensagem envenenada nunca pode parar o consumo.

## Latência e vazão

**15. Como você garante os 500 ms?**
> Com um orçamento por etapa: lote ~50 ms, Redis ~5 ms, regras microssegundos, alerta ~20 ms. Dá ~80 ms esperados, folga de seis vezes. E meço: histograma `fraud_detection_latency` com SLO de 500 ms e alerta no p99.

**16. De onde você mede o "recebido em"?**
> Do timestamp do registro no Kafka. Em produção, configuraria o tópico com LogAppendTime, para a medida usar o relógio do broker e não do produtor.

**17. Qual o gargalo?**
> I/O. O motor de regras faz 1,7 milhão de avaliações por segundo num thread. O que pesa é a ida ao Redis e a confirmação do alerta no Kafka. Por isso uma ida só ao Redis, com Lua, e o resto assíncrono.

**18. Quantas instâncias para 25 mil TPS?**
> Ponto de partida: 8 instâncias com 8 consumidores cada, casando com 64 partições, com N+2 de folga. O número real sai do teste de carga.

**19. Como escala?**
> Horizontalmente até o número de partições. O autoscaling olha o lag do consumidor, não CPU: lag crescendo é o sinal de que a entrada passou da capacidade.

**20. Por que virtual threads?**
> O trabalho é bloqueante: espera Redis e Kafka. Virtual threads permitem milhares de esperas simultâneas com código sequencial simples. O semáforo limita a concorrência para não passar do pool de conexões do Redis.

**21. Qual o risco das virtual threads?**
> Pinning: bloco `synchronized` com I/O dentro prende a thread de sistema. O caminho quente não faz I/O dentro de `synchronized`. Também monitoro o pool do Redis, porque concorrência demais vira fila no pool.

## Estado e Redis

**22. Por que o estado fica no Redis e não no Kafka Streams ou Flink?**
> Instâncias sem estado escalam e fazem deploy sem migrar nada. Com estado local, cada rebalance reconstrói o RocksDB a partir do changelog, o que pode levar minutos. Flink vale a pena se surgirem regras de sequência complexas (CEP).

**23. Por que Redis e não DynamoDB?**
> Latência e estruturas nativas. Janela deslizante é um ZSET com `ZCOUNT`. Com DynamoDB, cada operação custa ~5 a 10 ms e a janela teria que ser montada no código. Caberia no orçamento, com menos folga.

**24. O que o script Lua faz?**
> Numa ida só e de forma atômica: confere se o evento já foi visto, lê a localização anterior e se o dispositivo é conhecido, registra a transação, conta as janelas de 1 min, 10 min e 1 h, e guarda um retrato do resultado com TTL.

**25. Por que guardar o "retrato"?**
> Para a reentrega dar o mesmo resultado. Sem ele, se o evento voltasse, a compra seria contada duas vezes e a localização anterior seria a própria compra. Com ele, a segunda avaliação é idêntica à primeira.

**26. E no Redis Cluster, o Lua funciona com várias chaves?**
> Só se estiverem no mesmo slot. Todas as chaves da conta usam a hash tag `{a:<conta>}`, então caem no mesmo shard.

**27. Quanto de memória?**
> A conta está na ARQUITETURA: idempotência por 2 h e retrato por 15 min dão ~8 GB na média de 8 mil TPS. Por 24 h seriam ~70 GB, por isso os TTLs curtos.

**28. E se o Redis perder dados num failover?**
> O contexto fica incompleto por até 1 hora (as janelas se recompõem sozinhas). Nenhum evento se perde, porque o evento está no Kafka. Uso AOF a cada segundo e réplica para reduzir isso.

**29. De onde vem o perfil do cliente?**
> Da base de clientes, por CDC, gravado no Redis. Nunca consulto a base de clientes de forma síncrona por evento: ela não aguentaria 25 mil por segundo e colocaria a latência dela no meu SLO.

## Idempotência e consistência

**30. Como garante que cada evento é processado uma vez?**
> Processado pode acontecer mais de uma vez; o efeito acontece uma vez só. Cinco camadas: marco como processado só depois de publicar; o contexto é idempotente por evento; o `alertId` é derivado do `eventId`; o produtor Kafka é idempotente; e o push leva uma chave de idempotência.

**31. Por que não exactly-once com transações do Kafka?**
> Elas cobrem offset e alerta, mas não o Redis nem o provedor de push. Eu continuaria precisando de idempotência fora do Kafka, e pagaria latência de commit transacional por lote.

**32. Por que marcar como processado depois e não antes?**
> Antes, se a instância caísse entre marcar e publicar, o alerta se perderia para sempre. Depois, o pior caso é uma duplicata no tópico, que o `alertId` resolve.

**33. E se o store de idempotência estiver fora?**
> Fail-open: processo assim mesmo. A duplicata eventual é absorvida pelo contexto idempotente e pelo `alertId`. Parar a detecção por causa de deduplicação seria pior.

**34. E duplicata que chega depois do TTL de 2 h?**
> É reavaliada, e o alerta sai com o mesmo `alertId`, que o consumidor descarta. Se isso for comum, evoluo para um filtro de Bloom, que guarda janelas longas com pouca memória.

**35. Como o consumidor de alertas deduplica?**
> Pelo header `alert-id`, sem abrir o JSON. O serviço de notificação guarda os enviados por chave de idempotência por 7 dias.

**36. A ordem dos alertas é garantida?**
> Por conta, sim: a chave do alerta também é a conta. Entre contas diferentes, não precisa.

## Regras e DSL

**37. Como uma regra nova entra sem deploy?**
> O analista envia o JSON ao admin, que valida e publica no tópico compactado de regras. Todas as instâncias leem e trocam a versão de forma atômica, em segundos. Uma instância que sobe depois recebe a versão mais recente.

**38. Por que uma DSL própria e não Drools?**
> Drools é poderoso e pesado. Precisava de três coisas: segurança (não executar código vindo de configuração), velocidade e validação com mensagem clara. A DSL é fechada, compila para uma árvore na carga e avalia em microssegundos.

**39. E se precisarem de uma condição que a DSL não tem?**
> Combinar condições existentes não exige deploy. Uma condição nova, como uma métrica nova, exige código e revisão. É proposital: mudar o que a regra combina é configuração; mudar o que ela sabe medir é engenharia.

**40. Como testar uma regra antes de ativar?**
> Três passos: validação no endpoint `/validate` (pode rodar no CI das regras); modo sombra em produção, que mede quantas vezes ela dispararia sem alertar ninguém; e, como evolução, backtesting sobre as decisões do lake.

**41. O que é a lógica de três valores?**
> Cada condição responde verdadeiro, falso ou indeterminado. Sem o Redis, "mais de 5 compras no minuto" fica indeterminado: não gera falso positivo e fica registrado que a avaliação foi parcial.

**42. Como funciona o threshold dinâmico?**
> A regra compara com o perfil do cliente: `{ "amount": { "gt": { "avgTicketTimes": 5 } } }` dispara acima de 5 vezes o ticket médio daquele cliente. R$ 1.500 é normal para um e suspeito para outro.

**43. E duas instâncias com versões diferentes de regra?**
> Pode acontecer por alguns segundos. Cada decisão registra a versão usada, há métrica da versão por instância e alerta se divergirem por mais de 5 minutos.

**44. Quem pode mudar regra?**
> No case, uma chave. Em produção: OIDC com papel específico, aprovação em duas etapas (quem escreve não aprova), trilha de auditoria e o histórico de versões no tópico e no lake.

## Resiliência

**45. O que acontece se o Redis cair?**
> Modo degradado: as regras sem estado seguem, as com estado ficam indeterminadas, e o alerta sai marcado como degradado. O circuit breaker abre e as chamadas falham na hora, sem pagar o timeout em cada evento. O health continua UP, para o orquestrador não derrubar todas as instâncias.

**46. E se o provedor de push cair?**
> Os alertas internos seguem normais, porque a notificação é outro serviço. O breaker abre, as notificações vão para a DLQ e são reprocessadas quando o provedor volta, sem push duplicado.

**47. E se o Kafka não confirmar o alerta?**
> Retry com backoff exponencial e jitter. Esgotado, o evento vai para a DLQ, e o lote só é confirmado depois. Se nem a DLQ aceitar, o lote não é confirmado e o Kafka entrega de novo.

**48. Por que jitter no retry?**
> Sem jitter, as tentativas de muitos eventos chegam juntas e viram uma onda que derruba o serviço que estava se recuperando.

**49. Uma regra com bug pode derrubar o motor?**
> Não. A exceção é isolada por regra: ela vira indeterminada naquele evento, as outras seguem, e conta numa métrica.

**50. Por que o Redis fora não derruba o readiness?**
> Porque o orquestrador tiraria todas as instâncias ao mesmo tempo, e uma degradação viraria indisponibilidade total. O liveness olha só o que reiniciar resolve: consumidor travado.

## Segurança e LGPD

**51. Como é a segurança ponta a ponta?**
> TLS em tudo e mTLS entre serviços; criptografia em repouso com KMS no Kafka, Redis, S3 e backups; ACL por tópico; segredos no Secrets Manager; e o motor só recebe dados tokenizados.

**52. Onde aparece dado pessoal?**
> Em lugar nenhum que não precise. O cartão chega como token. Métricas não têm ID. Logs e traces têm o ID interno do evento, não CPF nem cartão. A notificação mostra valor e loja, nunca o cartão. O registro de decisões tem só IDs, score e regras.

**53. E a base legal da LGPD?**
> A base exata é definida pelo jurídico, mas a LGPD prevê a prevenção à fraude e a segurança do titular, além de execução de contrato e legítimo interesse. Do lado técnico aplico minimização, retenção definida por tópico e explicabilidade: cada alerta diz quais regras dispararam, o que sustenta o direito de revisão de decisão automatizada (art. 20).

**54. Como protege o admin de regras?**
> Mudar uma regra pode desligar a detecção, então é operação crítica: autenticação forte, papel específico, aprovação em duas etapas, auditoria e alerta quando uma regra é desligada.

## Observabilidade e operação

**55. Como o SRE sabe que está tudo bem?**
> Pelo painel: eventos por segundo, latência p99 contra 500 ms, lag do Kafka, alertas por gravidade, disparos por regra, modo degradado, DLQ e versão das regras por instância.

**56. Aumento súbito de falsos positivos: o que fazer?**
> O alerta `PicoDeAlertasPorRegra` aponta qual regra está disparando três vezes acima do normal. A primeira ação é o kill switch: muda a regra para sombra ou desligada em segundos, sem deploy. Depois investiga com as decisões do lake.

**57. Queda de throughput?**
> Lag crescendo e eventos por segundo abaixo do normal. Olho primeiro dependências lentas (Redis, broker), depois partição quente, depois CPU. Escalo consumidores até o número de partições.

**58. Por que o autoscaling pelo lag e não por CPU?**
> Porque o motor espera I/O: pode estar atrasado com CPU baixa. Lag é a medida direta de "estou ficando para trás".

**59. Como você segue um alerta de ponta a ponta?**
> Pelo trace: o `traceparent` viaja no header do Kafka, então a origem, a detecção e a notificação aparecem num trace só no Datadog ou no Dynatrace.

**60. Por que não colocar o ID da conta como tag da métrica?**
> Cada valor distinto vira uma série. Milhões de contas derrubariam o Prometheus e, em ferramenta comercial, virariam custo. ID vai no trace e no log.

## Testes, deploy e cloud

**61. Qual a estratégia de testes?**
> Unitários no núcleo (39 testes, sem infraestrutura), teste de contrato do Lua contra um Redis real, teste do parser com as saídas reais do Lua, e, como próximos passos, integração com Testcontainers, carga com o gerador e testes de caos derrubando dependências.

**62. Como faria o deploy sem impacto?**
> Rolling update com o assignor cooperativo, para não parar todas as partições. Regra nova entra em sombra. Mudança de código grande: canário com uma fração das partições, comparando as decisões com a versão anterior.

**63. Como rodaria na AWS?**
> MSK para Kafka, ElastiCache para Redis em modo cluster, ECS ou EKS para os serviços, Secrets Manager e KMS, Firehose levando decisões para o S3 e Athena para consulta.

**64. E multi-região?**
> Ativo-passivo: o estado do Redis seria reconstruído ou replicado; os tópicos espelhados com MirrorMaker. Ativo-ativo exigiria o estado da conta numa região só, com roteamento por conta.

## Evolução e visão

**65. Como entraria um modelo de machine learning?**
> Como mais um sinal da regra: uma condição `modelScore` alimentada por um serviço de inferência com timeout curto, que vira indeterminado se falhar. As features já estão no retrato do Redis, e as decisões do lake viram dado de treino quando cruzadas com as fraudes confirmadas.

**66. O que você faria com mais tempo?**
> Testes de integração e carga com infraestrutura real, interface para analistas com backtesting, reprocessamento automático do período degradado, agregação de alertas em incidentes e Avro com Schema Registry.

**67. E compras feitas por agentes de IA em nome do cliente?**
> A transação passa a carregar quem agiu (cliente ou agente), qual agente e o mandato: limite, categorias e validade. Isso vira condição na DSL, por exemplo "agente comprando acima do limite do mandato". E as regras de velocidade precisam de contadores separados, porque agente faz rajada legítima.

**68. Um agente que repete a compra depois de timeout gera alerta duplicado?**
> Não, se o evento tiver o mesmo `eventId`: o contexto é idempotente e o `alertId` é o mesmo. E a origem precisa exigir chave de idempotência no pedido de pagamento, senão vira cobrança dupla antes de chegar em mim.

**69. E se o cliente revogar a permissão do agente com a compra em andamento?**
> A revogação vira evento, distribuído como as regras, e entra no contexto do Redis em segundos. Compra de agente com mandato revogado é alerta grave. Bloquear de fato depende do autorizador, porque o motor só alerta.

**70. Como diferenciar um agente legítimo de um robô malicioso?**
> Pela identidade: o agente legítimo vem com credencial e mandato verificados pelo emissor. Sem mandato, é tratado como cliente comum, e padrões de automação (rajada, intervalos regulares) somam score.

**71. Como você usou IA no case?**
> Está declarado em USO-DE-IA: onde a IA gerou, onde eu decidi e como validei. A banca pode perguntar de qualquer parte, e eu respondo por todas as decisões.

## Arquitetura e código

**72. Por que Clean Architecture num case de 7 dias?**
> Porque o valor está no motor de regras e nos casos de uso, e eles precisam ser testados sem infraestrutura e sobreviver à troca de tecnologia. O custo foi pequeno: portas, DTOs e uma classe de fiação por serviço. E as regras de dependência rodam como teste, então a arquitetura não se desfaz sozinha.

**73. Como você garante que alguém não importa o Kafka no domínio?**
> Com testes ArchUnit no `mvn verify`: domínio e aplicação não podem depender de Jackson, Kafka, Redis, Quarkus, Micrometer nem OpenTelemetry. Ao ligar essas regras elas já acharam duas violações minhas, uma porta com tipo da implementação e constantes `NOOP` dentro das interfaces.

**74. Por que DTOs de contrato se o record de domínio já serializa?**
> Porque o formato do tópico e o modelo de negócio mudam por motivos diferentes. Com o record de domínio no fio, qualquer renomeação interna quebra todo consumidor. O DTO também deixa a invariante do domínio recusar mensagem malformada.

**75. Por que não separar em módulos Maven?**
> Forçaria a regra no compilador, mas triplicaria `pom.xml` e fiação. Troquei isso por ArchUnit, que dá a mesma garantia com menos custo. As dependências já apontam para o lado certo, então dividir depois é mecânico.

**76. Onde fica a regra de negócio do kill switch?**
> Em `RuleSetManagementService`: a versão sempre cresce e o kill switch é a mesma regra com outro modo e a versão seguinte. O controller REST só autentica e traduz exceção em status. Antes essa lógica morava no controller e não era testável sem HTTP.

**77. O que o teste de ponta a ponta achou que os testes unitários não acharam?**
> O reprocessamento da DLQ devolvia zero com a fila cheia: o laço parava no primeiro `poll` vazio, que acontece enquanto o consumidor ainda entra no grupo. Era um defeito anterior à refatoração. Agora espera a atribuição de partições. É o argumento para ter Testcontainers como próximo passo.

**78. Por que a política de falha ficou em decoradores?**
> Para o caso de uso só orquestrar. "Na dúvida, processa" e "sem contexto, avalia degradado" são políticas, e ficam num lugar só e testáveis. O trade-off é que são montadas no construtor do serviço, então não são trocáveis de fora, e isso é proposital.
