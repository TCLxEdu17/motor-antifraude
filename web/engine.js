// Porta em JavaScript do motor de regras do fraud-core (mesma DSL, mesma semântica).
// Roda no navegador para a demonstração; a versão de produção é a Java.

export const T = 'TRUE', F = 'FALSE', U = 'UNKNOWN';
const WINDOWS = { '1m': 60_000, '10m': 600_000, '1h': 3_600_000 };
const OPS = {
  gt: (a, b) => a > b, gte: (a, b) => a >= b, lt: (a, b) => a < b,
  lte: (a, b) => a <= b, eq: (a, b) => a === b, neq: (a, b) => a !== b,
};
const TEXT_FIELDS = { channel: 'channel', country: 'country', currency: 'currency', mcc: 'mcc', merchant: 'merchantId' };
const tv = (b) => (b ? T : F);

export class InvalidRuleSet extends Error {}
const fail = (path, msg) => { throw new InvalidRuleSet(`${path}: ${msg}`); };

// ---------- parser ----------
export function parseRuleSet(input) {
  let root;
  try { root = typeof input === 'string' ? JSON.parse(input) : input; }
  catch (e) { fail('$', 'JSON malformado (' + e.message + ')'); }
  if (!root || typeof root !== 'object') fail('$', 'esperado objeto');
  const version = reqInt(root, 'version', '$');
  const alertThreshold = reqInt(root, 'alertThreshold', '$');
  const highSeverityThreshold = reqInt(root, 'highSeverityThreshold', '$');
  if (version < 1) fail('$.version', 'deve ser ≥ 1');
  if (alertThreshold < 1 || alertThreshold > 100) fail('$.alertThreshold', 'entre 1 e 100');
  if (highSeverityThreshold < alertThreshold || highSeverityThreshold > 100)
    fail('$.highSeverityThreshold', 'deve ficar entre alertThreshold e 100');
  if (!Array.isArray(root.rules) || root.rules.length === 0) fail('$.rules', 'esperada lista não vazia');
  const ids = new Set();
  const rules = root.rules.map((r, i) => {
    const p = `$.rules[${i}]`;
    if (typeof r.id !== 'string' || !/^[a-z0-9][a-z0-9-]{1,63}$/.test(r.id)) fail(p + '.id', 'minúsculas, números e hífen (2 a 64)');
    if (ids.has(r.id)) fail(p + '.id', `id repetido "${r.id}"`);
    ids.add(r.id);
    const mode = r.mode ?? 'SHADOW';
    if (!['ACTIVE', 'SHADOW', 'DISABLED'].includes(mode)) fail(p + '.mode', 'ACTIVE, SHADOW ou DISABLED');
    const weight = reqInt(r, 'weight', p);
    if (weight < 0 || weight > 100) fail(p + '.weight', 'entre 0 e 100');
    if (!r.when) fail(p + '.when', 'obrigatório');
    return { id: r.id, description: r.description ?? r.id, mode, weight, when: r.when, cond: parseCond(r.when, p + '.when') };
  });
  return { version, alertThreshold, highSeverityThreshold, rules };
}

function reqInt(o, k, p) {
  if (!Number.isInteger(o[k])) fail(`${p}.${k}`, 'inteiro obrigatório');
  return o[k];
}

function single(obj, path) {
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) fail(path, 'esperado objeto');
  const keys = Object.keys(obj);
  if (keys.length !== 1) fail(path, 'esperada exatamente uma chave, veio: ' + (keys.join(', ') || 'nenhuma'));
  return [keys[0], obj[keys[0]]];
}

function opOf(value, path, extra = []) {
  const keys = Object.keys(value ?? {}).filter((k) => !extra.includes(k));
  if (keys.length !== 1 || !OPS[keys[0]]) fail(path, 'esperado um operador: ' + Object.keys(OPS).join(', '));
  return [keys[0], value[keys[0]]];
}

function parseCond(node, path) {
  const [key, value] = single(node, path);
  const here = `${path}.${key}`;
  switch (key) {
    case 'all': case 'any': {
      if (!Array.isArray(value) || value.length === 0) fail(here, 'esperada lista não vazia');
      const cs = value.map((c, i) => parseCond(c, `${here}[${i}]`));
      return key === 'all'
        ? (x) => { let unk = false; for (const c of cs) { const r = c(x); if (r === F) return F; if (r === U) unk = true; } return unk ? U : T; }
        : (x) => { let unk = false; for (const c of cs) { const r = c(x); if (r === T) return T; if (r === U) unk = true; } return unk ? U : F; };
    }
    case 'not': { const c = parseCond(value, here); return (x) => { const r = c(x); return r === U ? U : r === T ? F : T; }; }
    case 'amount': {
      const [op, arg] = opOf(value, here);
      if (typeof arg === 'number') return ({ tx }) => tv(OPS[op](tx.amountCents, arg));
      if (arg && typeof arg.avgTicketTimes === 'number') {
        const k = arg.avgTicketTimes;
        return ({ tx, f }) => (!f.available || !f.profile ? U : tv(OPS[op](tx.amountCents, f.profile.avgTicketCents * k)));
      }
      return fail(`${here}.${op}`, 'esperado número ou { "avgTicketTimes": N }');
    }
    case 'hour': {
      if (value?.between) {
        const [a, b] = value.between;
        if (![a, b].every((h) => Number.isInteger(h) && h >= 0 && h <= 23)) fail(here + '.between', 'horas entre 0 e 23');
        return ({ hour }) => tv(a <= b ? hour >= a && hour < b : hour >= a || hour < b);
      }
      const [op, arg] = opOf(value, here);
      return ({ hour }) => tv(OPS[op](hour, arg));
    }
    case 'channel': case 'country': case 'currency': case 'mcc': case 'merchant': {
      const field = TEXT_FIELDS[key];
      const [op, arg] = single(value, here);
      if (op === 'in' || op === 'notIn') {
        if (!Array.isArray(arg)) fail(`${here}.${op}`, 'esperada lista');
        const set = new Set(arg);
        return ({ tx }) => tv(set.has(tx[field]) !== (op === 'notIn'));
      }
      if (op !== 'eq' && op !== 'neq') fail(here, 'operadores: eq, neq, in, notIn');
      if (arg && arg.profile === 'homeCountry')
        return ({ tx, f }) => (!f.available || !f.profile ? U : tv((tx[field] === f.profile.homeCountry) === (op === 'eq')));
      return ({ tx }) => tv((tx[field] === arg) === (op === 'eq'));
    }
    case 'txCount': case 'amountSum': {
      if (!WINDOWS[value?.window]) fail(here + '.window', 'janelas: 1m, 10m, 1h');
      const w = value.window;
      const [op, arg] = opOf(value, here, ['window']);
      const map = key === 'txCount' ? 'counts' : 'sums';
      return ({ f }) => (!f.available ? U : tv(OPS[op](f[map][w], arg)));
    }
    case 'travelSpeedKmh': {
      const [op, arg] = opOf(value, here);
      return ({ tx, f }) => {
        if (tx.lat == null) return F;
        if (!f.available) return U;
        if (!f.prevLoc) return F;
        const hours = Math.max(tx.ts - f.prevLoc.ts, 60_000) / 3_600_000;
        return tv(OPS[op](distanceKm(f.prevLoc.lat, f.prevLoc.lon, tx.lat, tx.lon) / hours, arg));
      };
    }
    case 'newDevice': {
      if (typeof value !== 'boolean') fail(here, 'esperado true ou false');
      return ({ tx, f }) => (!tx.deviceId ? F : !f.available ? U : tv(!f.deviceKnown === value));
    }
    default: return fail(here, `condição desconhecida "${key}"`);
  }
}

export function distanceKm(lat1, lon1, lat2, lon2) {
  const r = (d) => (d * Math.PI) / 180;
  const a = Math.sin(r(lat2 - lat1) / 2) ** 2 + Math.cos(r(lat1)) * Math.cos(r(lat2)) * Math.sin(r(lon2 - lon1) / 2) ** 2;
  return 6371 * 2 * Math.asin(Math.sqrt(a));
}

const hourFmt = new Intl.DateTimeFormat('en-US', { hour: 'numeric', hourCycle: 'h23', timeZone: 'America/Sao_Paulo' });
export const localHour = (ts) => Number(hourFmt.format(ts)) % 24;

// ---------- avaliação ----------
export function evaluate(ruleSet, tx, f) {
  const x = { tx, f, hour: localHour(tx.ts) };
  const hits = [], shadowHits = [], undetermined = [], failed = [];
  for (const r of ruleSet.rules) {
    if (r.mode === 'DISABLED') continue;
    let res;
    try { res = r.cond(x); } catch { failed.push(r.id); res = U; }
    if (res === U) { undetermined.push(r.id); continue; }
    if (res !== T) continue;
    (r.mode === 'ACTIVE' ? hits : shadowHits).push({ id: r.id, weight: r.weight, description: r.description });
  }
  const score = Math.min(100, hits.reduce((s, h) => s + h.weight, 0));
  const alert = score >= ruleSet.alertThreshold;
  return {
    score, alert, hits, shadowHits, undetermined, failed,
    severity: !alert ? null : score >= ruleSet.highSeverityThreshold ? 'HIGH' : 'MEDIUM',
    degraded: !f.available, ruleSetVersion: ruleSet.version,
  };
}

// ---------- "Redis" em memória: mesma semântica do enrich.lua ----------
export class FeatureStore {
  constructor() { this.accounts = new Map(); this.snapshots = new Map(); this.down = false; }
  account(id) {
    let a = this.accounts.get(id);
    if (!a) { a = { txs: [], loc: null, devices: new Set(), profile: null }; this.accounts.set(id, a); }
    return a;
  }
  seedProfile(id, profile, devices = []) { const a = this.account(id); a.profile = profile; devices.forEach((d) => a.devices.add(d)); }
  enrich(tx) {
    if (this.down) throw new Error('redis indisponível');
    const snap = this.snapshots.get(tx.eventId);
    if (snap) return snap; // reentrega: mesmo retrato, sem contar de novo
    const a = this.account(tx.accountId);
    const prevLoc = a.loc;
    const deviceKnown = tx.deviceId ? a.devices.has(tx.deviceId) : null;
    a.txs.push({ ts: tx.ts, amount: tx.amountCents });
    a.txs = a.txs.filter((t) => t.ts > tx.ts - WINDOWS['1h']);
    const counts = {}, sums = {};
    for (const [w, ms] of Object.entries(WINDOWS)) {
      const inW = a.txs.filter((t) => t.ts > tx.ts - ms && t.ts <= tx.ts);
      counts[w] = inW.length; sums[w] = inW.reduce((s, t) => s + t.amount, 0);
    }
    if (tx.lat != null) a.loc = { lat: tx.lat, lon: tx.lon, ts: tx.ts };
    if (tx.deviceId) a.devices.add(tx.deviceId);
    const features = { available: true, counts, sums, prevLoc, deviceKnown, profile: a.profile };
    this.snapshots.set(tx.eventId, features);
    if (this.snapshots.size > 50_000) this.snapshots.delete(this.snapshots.keys().next().value);
    return features;
  }
}

export const UNAVAILABLE = { available: false, counts: {}, sums: {}, prevLoc: null, deviceKnown: null, profile: null };

// ---------- caso de uso: mesma ordem do DetectTransactionService ----------
export class Detector {
  constructor(ruleSet) {
    this.ruleSet = ruleSet; this.store = new FeatureStore(); this.processed = new Set();
  }
  process(tx) {
    const t0 = performance.now();
    if (!this.store.down && this.processed.has(tx.eventId)) return { outcome: 'DUPLICATE', tx, ms: performance.now() - t0 };
    let f;
    try { f = this.store.enrich(tx); } catch { f = UNAVAILABLE; }
    const ev = evaluate(this.ruleSet, tx, f);
    let alert = null;
    if (ev.alert) {
      alert = {
        alertId: 'alr-' + tx.eventId, eventId: tx.eventId, accountId: tx.accountId, amountCents: tx.amountCents,
        merchantId: tx.merchantId, channel: tx.channel, country: tx.country, score: ev.score, severity: ev.severity,
        hits: ev.hits, ruleSetVersion: ev.ruleSetVersion, degraded: ev.degraded, notifyCustomer: ev.severity === 'HIGH', ts: tx.ts,
      };
    }
    if (!this.store.down) this.processed.add(tx.eventId); // marcado só depois de "publicar"
    return { outcome: alert ? 'ALERTED' : 'CLEAN', tx, ev, alert, ms: performance.now() - t0 };
  }
}
