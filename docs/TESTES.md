# Estratégia de testes

A pirâmide segue o desenho: o valor está no núcleo (regras, idempotência, concorrência), então é ali que fica a maior parte dos testes, rápidos e sem infraestrutura. As integrações têm testes de contrato; o sistema inteiro, teste de carga e de falha.

## O que foi executado

| Camada | Teste | Resultado |
| --- | --- | --- |
| Motor de regras | 13 cenários: transação comum, rajada, threshold pelo perfil, deslocamento impossível, regra composta na madrugada, modo sombra, modo degradado, regra desligada, score limitado, horário que vira a meia-noite, lógica de três valores | ✅ |
| DSL | 9 cenários: conjunto padrão, modo padrão em sombra, erro com caminho, condição desconhecida (`script` recusado), dois operadores, IDs repetidos, thresholds incoerentes, JSON malformado, horário inválido | ✅ |
| Registro e administração de regras | Troca sem reiniciar, ignora versão antiga, conjunto inválido não substitui; **kill switch publica a mesma regra em outro modo com a versão seguinte, regra inexistente e versão que não cresce não publicam nada**; editor de documento preserva o resto | ✅ |
| Contratos | `TransactionMessage` e `AlertMessage` sobrevivem à ida e volta pelo JSON; mensagem malformada ainda é barrada pelo domínio | ✅ |
| Retry e segurança | Backoff com jitter, última falha propaga; chave de admin em tempo constante | ✅ |
| **Arquitetura (ArchUnit)** | Regra de dependência entre camadas, núcleo sem framework, portas são interfaces, sem ciclos; adaptadores: saída não conhece entrada, entrada chama `UseCase` | ✅ |
| Caso de uso de detecção | Rajada gera um alerta; evento repetido não duplica; **reentrega depois de falha do broker não conta a compra duas vezes**; Redis fora não para o detector; idempotência fora processa mesmo assim | ✅ |
| Caso de uso de notificação | Grave notifica, médio não, repetido não, rajada da mesma conta gera um push só, falha do provedor não marca como enviado, texto sem dado sensível | ✅ |
| Executor por chave | Ordem dentro da chave, paralelismo entre chaves, falha isolada | ✅ |
| Script Lua (contrato) | `scripts/test-lua.sh` contra Redis 7 real: contagem, dispositivo, localização anterior, **reentrega devolve o mesmo retrato**, três janelas, transação sem dispositivo | ✅ |
| Parser Java do retrato | Saídas reais do Lua convertidas para o domínio | ✅ |
| Benchmark do núcleo | 1,7 mi avaliações/s; caso de uso em memória ~138 mil eventos/s em 2 vCPUs | ✅ |

**Total: 68 testes automatizados passando (59 no núcleo, 6 na detecção, 3 na notificação), mais 7 verificações do contrato do Lua.** O `mvn clean verify` completo, incluindo o empacotamento Quarkus dos dois serviços (que valida a injeção de dependências), passa.

**Verificação de ponta a ponta (manual, com `docker compose`):** evento suspeito gera alerta e push com chave de idempotência; o mesmo evento reenviado é barrado (`outcome=duplicate`, um só alerta no tópico); kill switch faz o round-trip pelo tópico compactado e aplica a v2; com o provedor de push parado a detecção segue e a mensagem vai para a DLQ; o reprocessamento entrega, e uma segunda execução não duplica. Esse teste achou um defeito do reprocessamento, já corrigido (ver [CLEAN-ARCHITECTURE](CLEAN-ARCHITECTURE.md)).

> Transparência: o build completo (`mvn clean verify`) foi executado na máquina de desenvolvimento, inclusive o empacotamento Quarkus. Ainda não há teste de integração automatizado com Kafka e Redis reais (ver próximos passos).

## Como rodar

```bash
mvn -pl fraud-core test                               # núcleo
mvn -pl detection-service test                        # parser do retrato
docker compose up -d redis && ./scripts/test-lua.sh   # contrato do Lua
mvn -pl fraud-core test-compile exec:java \
    -Dexec.mainClass=br.com.fraudengine.core.infrastructure.bench.EngineBenchmark -Dexec.classpathScope=test
```

## Próximos passos (não implementados)

| Tipo | O que cobre | Ferramenta |
| --- | --- | --- |
| Integração | Consumidor + Redis + Kafka reais: ordem por conta, commit, DLQ, troca de regras pelo tópico | `@QuarkusTest` + Testcontainers (Kafka, Redis) |
| Contrato de eventos | Esquema de transação e de alerta compatível entre versões | Schema Registry com compatibilidade backward |
| Carga | 25 mil TPS sustentados, p99 < 500 ms, lag estável | `load-generator` + Grafana; meta: 1h no pico e 10 min a 2x |
| Caos | Derrubar Redis, broker, provedor de push e uma instância durante a carga; verificar nenhum evento perdido e nenhum alerta duplicado | Scripts com `docker compose stop` / Toxiproxy para latência |
| Reconciliação | Contar eventos de entrada contra decisões registradas: nenhum evento sem decisão | Job sobre o lake |
| Backtesting de regra | Nova regra avaliada sobre as decisões passadas antes de sair de sombra | `RuleEngine` (função pura) sobre o lake |
| Mutação | Qualidade dos testes do motor | PIT |

## Critérios de aceite para produção

- p99 de detecção abaixo de 500 ms a 25 mil TPS por 1 hora.
- Zero eventos sem decisão na reconciliação.
- Zero alertas duplicados por `alertId` no consumidor.
- Com o Redis fora por 10 minutos: nenhuma perda, alertas marcados como degradados, recuperação automática.
