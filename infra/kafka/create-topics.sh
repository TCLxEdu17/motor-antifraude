#!/bin/bash
# Cria os tópicos do motor. Localmente com 1 réplica; em produção RF=3 e min.insync.replicas=2.
set -euo pipefail
K="/opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092"

create() {
  $K --create --if-not-exists --topic "$1" --partitions "$2" --replication-factor 1 ${3:+--config "$3"} ${4:+--config "$4"}
}

# Transações: particionado por conta. Em produção, 64 partições (ver docs/ARQUITETURA.md).
create fraud.transactions.v1      12 retention.ms=604800000
# Alertas: canal interno, consumido pela equipe antifraude e pela notificação.
create fraud.alerts.v1             6 retention.ms=2592000000
# Decisões de todos os eventos: auditoria, falso positivo, backtesting (vai para o lake).
create fraud.decisions.v1          6 retention.ms=604800000
# Regras: compactado, guarda só a última versão. Uma partição para garantir ordem.
create fraud.rules.v1              1 cleanup.policy=compact
# DLQs
create fraud.transactions.dlq.v1   3 retention.ms=2592000000
create fraud.notifications.dlq.v1  3 retention.ms=2592000000

$K --list
