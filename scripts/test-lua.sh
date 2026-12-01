#!/bin/bash
# Teste de contrato do enrich.lua contra um Redis real (redis-server local ou o do docker compose).
#   ./scripts/test-lua.sh            -> usa redis na porta 6379
#   REDIS_PORT=6390 ./scripts/test-lua.sh
set -euo pipefail
PORT="${REDIS_PORT:-6379}"
S="$(dirname "$0")/../detection-service/src/main/resources/lua/enrich.lua"
A="{a:lua-test-$RANDOM}"
T0=1795000000000
cli() { redis-cli -p "$PORT" "$@"; }
ev() { cli --eval "$S" "$A:snap:$1" "$A:tx" "$A:loc" "$A:dev" "$A:profile" , "$1" "$2" "$3" "$4" "$5" "$6" "60000,600000,3600000" 86400 3600000 15552000; }
check() { if echo "$1" | grep -q "$2"; then echo "  ok   $3"; else echo "  FALHOU $3: $1"; exit 1; fi; }

cli hset "$A:profile" avgTicketCents 20000 homeCountry BR >/dev/null
R1=$(ev e1 $T0 8000 -23.55 -46.63 dev-1)
check "$R1" '"counts":\[1,1,1\]' "primeira transação conta 1"
check "$R1" '"deviceKnown":0'   "dispositivo novo"
R2=$(ev e2 $((T0+1200000)) 45000 38.72 -9.14 dev-1)
check "$R2" '"prevLat":-23.55'  "localização anterior é a de São Paulo"
check "$R2" '"deviceKnown":1'   "dispositivo agora é conhecido"
R3=$(ev e2 $((T0+1200000)) 45000 38.72 -9.14 dev-1)
[ "$R2" == "$R3" ] && echo "  ok   reentrega devolve o mesmo retrato" || { echo "  FALHOU reentrega"; exit 1; }
for i in 3 4 5 6 7; do ev e$i $((T0+1200000+i*1000)) 1000 "" "" "" >/dev/null; done
R8=$(ev e8 $((T0+1210000)) 1000 "" "" "")
check "$R8" '"counts":\[7,7,8\]' "janelas de 1 min, 10 min e 1 h"
check "$R8" '"deviceKnown":-1'  "transação sem dispositivo"
cli del "$A:tx" "$A:loc" "$A:dev" "$A:profile" >/dev/null
echo "Lua OK"
