# Referência da DSL de regras

As regras são JSON. Um conjunto inválido é recusado inteiro, com o caminho do erro, e a versão anterior continua valendo.

## Conjunto

```json
{
  "version": 2,
  "alertThreshold": 50,
  "highSeverityThreshold": 80,
  "rules": [ ... ]
}
```

| Campo | Regra |
| --- | --- |
| `version` | Inteiro maior que a versão em uso. Versão igual ou menor é ignorada |
| `alertThreshold` | Score a partir do qual há alerta (1 a 100) |
| `highSeverityThreshold` | Score a partir do qual o alerta é grave e o cliente recebe push (≥ `alertThreshold`) |

## Regra

```json
{ "id": "valor-alto", "description": "Acima de R$ 5.000", "mode": "ACTIVE", "weight": 30,
  "when": { "amount": { "gt": 500000 } } }
```

| Campo | Regra |
| --- | --- |
| `id` | Minúsculas, números e hífen, 2 a 64 caracteres, único no conjunto |
| `mode` | `ACTIVE` (conta no score), `SHADOW` (só mede), `DISABLED`. **Padrão: `SHADOW`** |
| `weight` | 0 a 100, somado ao score quando a regra dispara |
| `when` | Uma condição (abaixo). Cada objeto de condição tem exatamente uma chave |

## Condições

| Condição | Exemplo | Observação |
| --- | --- | --- |
| Valor (centavos) | `{ "amount": { "gt": 500000 } }` | Operadores: `gt`, `gte`, `lt`, `lte`, `eq`, `neq` |
| Valor × perfil | `{ "amount": { "gt": { "avgTicketTimes": 5 } } }` | Threshold dinâmico por cliente; indeterminado sem perfil |
| Hora local | `{ "hour": { "between": [23, 5] } }` | Início inclusivo, fim exclusivo; pode virar a meia-noite. Fuso: America/Sao_Paulo |
| Texto | `{ "channel": { "eq": "PIX" } }` | Campos: `channel`, `country`, `currency`, `mcc`, `merchant`. Operadores: `eq`, `neq`, `in`, `notIn` |
| Texto × perfil | `{ "country": { "neq": { "profile": "homeCountry" } } }` | País diferente do de residência |
| Lista | `{ "country": { "in": ["XA", "XB"] } }` | |
| Velocidade | `{ "txCount": { "window": "1m", "gt": 5 } }` | Janelas: `1m`, `10m`, `1h`. Conta a transação atual |
| Soma na janela | `{ "amountSum": { "window": "1h", "gt": 2000000 } }` | Em centavos, conta a atual |
| Deslocamento | `{ "travelSpeedKmh": { "gt": 900 } }` | Velocidade implícita desde a última compra localizada; não se aplica a transação sem localização |
| Dispositivo novo | `{ "newDevice": true }` | Não se aplica a transação sem dispositivo |
| E | `{ "all": [ c1, c2 ] }` | Falso se alguma for falsa; indeterminado se alguma for indeterminada e nenhuma falsa |
| Ou | `{ "any": [ c1, c2 ] }` | Verdadeiro se alguma for verdadeira |
| Não | `{ "not": c }` | Indeterminado continua indeterminado |

## Lógica de três valores

| | Verdadeiro | Falso | Indeterminado |
| --- | --- | --- | --- |
| **E** com Indeterminado | Indeterminado | Falso | Indeterminado |
| **OU** com Indeterminado | Verdadeiro | Indeterminado | Indeterminado |

Regra indeterminada não soma no score e é registrada na decisão (`undetermined`).

## Operações sem deploy

```bash
# validar (pode rodar no CI do repositório de regras)
curl -X POST localhost:8080/admin/rules/validate -H 'Content-Type: application/json' --data @regras.json

# publicar uma versão nova
curl -X PUT localhost:8080/admin/rules -H 'X-Admin-Key: …' -H 'Content-Type: application/json' --data @regras.json

# kill switch: só o modo de uma regra
curl -X POST 'localhost:8080/admin/rules/valor-alto/mode?mode=DISABLED' -H 'X-Admin-Key: …'
```

## Ciclo de vida recomendado

1. Regra nova entra em `SHADOW`.
2. Acompanhar `fraud_rule_hits_total{mode="shadow"}` e cruzar com fraudes confirmadas no lake.
3. Promover para `ACTIVE` com peso coerente com a precisão medida.
4. Em incidente de falso positivo, `DISABLED` em segundos; investigar depois.
