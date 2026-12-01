#!/bin/bash
# Envia cenários suspeitos para o tópico de transações, para a demonstração ao vivo.
#   ./scripts/send-suspicious.sh viagem   -> compra em São Paulo e, 20 min depois, em Lisboa
#   ./scripts/send-suspicious.sh rajada   -> 8 compras no mesmo minuto
#   ./scripts/send-suspicious.sh risco    -> R$ 7.500 em país de risco
#   ./scripts/send-suspicious.sh repetido -> o mesmo evento 3 vezes (idempotência: 1 alerta só)
set -euo pipefail
SCENARIO="${1:-viagem}"
ACC="acc-demo-$RANDOM"
now_iso()  { date -u +"%Y-%m-%dT%H:%M:%SZ"; }
ago_iso()  { date -u -d "-$1 minutes" +"%Y-%m-%dT%H:%M:%SZ" 2>/dev/null || date -u -v-"$1"M +"%Y-%m-%dT%H:%M:%SZ"; }

tx() { # eventId amountCents channel country lat lon device occurredAt
  local lat="${5:-null}" lon="${6:-null}" dev="${7:-}"
  [ -n "$dev" ] && dev="\"$dev\"" || dev=null
  echo "$ACC|{\"eventId\":\"$1\",\"transactionId\":\"trx-$1\",\"accountId\":\"$ACC\",\"cardToken\":\"tok-$ACC\",\"amountCents\":$2,\"currency\":\"BRL\",\"merchantId\":\"loja-demo\",\"mcc\":\"5411\",\"channel\":\"$3\",\"country\":\"$4\",\"latitude\":$lat,\"longitude\":$lon,\"deviceId\":$dev,\"occurredAt\":\"$8\"}"
}

produce() {
  docker exec -i kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:29092 \
    --topic fraud.transactions.v1 --property parse.key=true --property key.separator='|'
}

case "$SCENARIO" in
  viagem)
    { tx "evt-$RANDOM-1" 8000  POS BR -23.55 -46.63 "" "$(ago_iso 20)"
      tx "evt-$RANDOM-2" 45000 POS PT 38.72 -9.14 "" "$(now_iso)"; } | produce ;;
  rajada)
    for i in $(seq 1 8); do tx "evt-$RANDOM-$i" 5000 ECOMMERCE BR "" "" "dev-1" "$(now_iso)"; done | produce ;;
  risco)
    tx "evt-$RANDOM" 750000 ECOMMERCE XA "" "" "dev-1" "$(now_iso)" | produce ;;
  repetido)
    ID="evt-repetido-$RANDOM"; T="$(now_iso)"
    for i in 1 2 3; do tx "$ID" 750000 ECOMMERCE XA "" "" "dev-1" "$T"; done | produce ;;
  *) echo "cenário desconhecido: $SCENARIO"; exit 1 ;;
esac
echo "Enviado: $SCENARIO (conta $ACC). Veja com ./scripts/watch-alerts.sh"
