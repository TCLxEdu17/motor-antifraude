-- Enriquecimento de uma transação em UMA ida ao Redis.
--
-- Faz, de forma atômica:
--   1. se o evento já foi visto, devolve o mesmo retrato da primeira vez (idempotência);
--   2. lê o contexto ANTES de registrar a transação (localização anterior, dispositivo conhecido);
--   3. registra a transação no histórico da conta e conta as janelas de velocidade;
--   4. guarda o retrato com TTL e devolve em JSON.
--
-- Todas as chaves usam a hash tag {a:<conta>}, então caem no mesmo slot do Redis Cluster.
--
-- KEYS[1] retrato do evento      {a:ACC}:snap:EVENT
-- KEYS[2] histórico (ZSET)       {a:ACC}:tx       score = epoch ms, membro = "evento:valor"
-- KEYS[3] última localização     {a:ACC}:loc      hash lat, lon, ts
-- KEYS[4] dispositivos (SET)     {a:ACC}:dev
-- KEYS[5] perfil (HASH)          {a:ACC}:profile  avgTicketCents, homeCountry
--
-- ARGV[1] eventId        ARGV[2] ts (ms)        ARGV[3] valor (centavos)
-- ARGV[4] lat ou ''      ARGV[5] lon ou ''      ARGV[6] deviceId ou ''
-- ARGV[7] janelas em ms separadas por vírgula (ex.: 60000,600000,3600000)
-- ARGV[8] TTL do retrato (s)   ARGV[9] retenção do histórico (ms)   ARGV[10] TTL dos dispositivos (s)

local cached = redis.call('GET', KEYS[1])
if cached then
  return cached
end

local eventId = ARGV[1]
local ts = tonumber(ARGV[2])
local amount = tonumber(ARGV[3])
local lat = ARGV[4]
local lon = ARGV[5]
local device = ARGV[6]

-- contexto anterior a esta transação
local prev = redis.call('HMGET', KEYS[3], 'lat', 'lon', 'ts')
local deviceKnown = -1
if device ~= '' then
  deviceKnown = redis.call('SISMEMBER', KEYS[4], device)
end
local profile = redis.call('HMGET', KEYS[5], 'avgTicketCents', 'homeCountry')

-- registra a transação e limpa o que saiu da maior janela
redis.call('ZADD', KEYS[2], ts, eventId .. ':' .. ARGV[3])
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', ts - tonumber(ARGV[9]))
redis.call('PEXPIRE', KEYS[2], ARGV[9])

-- janelas de velocidade e soma (incluindo a transação atual)
local counts = {}
local sums = {}
for w in string.gmatch(ARGV[7], '([^,]+)') do
  local from = ts - tonumber(w)
  local members = redis.call('ZRANGEBYSCORE', KEYS[2], from, ts)
  local total = 0
  for _, m in ipairs(members) do
    local value = string.match(m, ':(%d+)$')
    if value then total = total + tonumber(value) end
  end
  table.insert(counts, #members)
  table.insert(sums, total)
end

-- atualiza a última localização só se esta transação for mais recente
if lat ~= '' then
  local prevTs = tonumber(prev[3])
  if (not prevTs) or ts >= prevTs then
    redis.call('HSET', KEYS[3], 'lat', lat, 'lon', lon, 'ts', ts)
    redis.call('PEXPIRE', KEYS[3], ARGV[9] * 24)
  end
end

if device ~= '' then
  redis.call('SADD', KEYS[4], device)
  redis.call('EXPIRE', KEYS[4], ARGV[10])
end

local snapshot = {
  counts = counts,
  sums = sums,
  deviceKnown = deviceKnown
}
if prev[1] then
  snapshot.prevLat = tonumber(prev[1])
  snapshot.prevLon = tonumber(prev[2])
  snapshot.prevTs = tonumber(prev[3])
end
if profile[1] then
  snapshot.avgTicketCents = tonumber(profile[1])
  snapshot.homeCountry = profile[2]
end

local encoded = cjson.encode(snapshot)
redis.call('SET', KEYS[1], encoded, 'EX', ARGV[8])
return encoded
