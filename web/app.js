import { parseRuleSet, Detector, InvalidRuleSet } from './engine.js';
import { DEFAULT_RULESET, RULESET_V2 } from './rules.js';

const $ = (id) => document.getElementById(id);
const brl = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
const money = (c) => brl.format(c / 100);
const hhmmss = (ts) => new Date(ts).toLocaleTimeString('pt-BR', { timeZone: 'America/Sao_Paulo' });

// ---------- estado ----------
let rawRuleSet = structuredClone(DEFAULT_RULESET);
const detector = new Detector(parseRuleSet(rawRuleSet));
const stats = { events: 0, alerts: 0, medium: 0, high: 0, degraded: 0, dup: 0, push: 0, cooldown: 0, dlq: 0 };
const hits = {};                  // ruleId -> { active, shadow }
const latencies = [];
const recent = [];                // timestamps para eventos/s
const seenAlertIds = new Set();   // consumidor de alertas deduplica por alertId
const sentPush = new Set();
const cooldownUntil = new Map();
const dlq = [];
let lastScenarioTx = null;
let running = false, timer = null, seq = 0;

// ---------- clientes simulados ----------
const CITIES = [
  ['São Paulo', -23.55, -46.63], ['Rio de Janeiro', -22.91, -43.17], ['Belo Horizonte', -19.92, -43.94],
  ['Curitiba', -25.43, -49.27], ['Porto Alegre', -30.03, -51.23], ['Recife', -8.05, -34.88],
  ['Salvador', -12.97, -38.5], ['Brasília', -15.79, -47.88], ['Fortaleza', -3.73, -38.52],
];
const MERCHANTS = ['mercado-bom-preco', 'posto-avenida', 'farmacia-central', 'padaria-sol', 'loja-online-tech', 'restaurante-praca', 'app-transporte'];
const N_ACCOUNTS = 20000;
const rnd = (a, b) => a + Math.random() * (b - a);
const pick = (xs) => xs[Math.floor(Math.random() * xs.length)];

function customer(id) {
  const n = Number(id.slice(2)) || 0;
  const city = CITIES[n % CITIES.length];
  const c = { id, city, avg: 8000 + (n % 40) * 1000, device: 'dev-' + id };
  if (!detector.store.accounts.get(id)?.profile)
    detector.store.seedProfile(id, { avgTicketCents: c.avg, homeCountry: 'BR' }, [c.device]);
  return c;
}

function tx(c, over = {}) {
  const channel = over.channel ?? pick(['POS', 'POS', 'POS', 'ECOMMERCE', 'PIX', 'APP']);
  const geo = channel === 'POS' || channel === 'ATM';
  return {
    eventId: 'evt-' + Date.now().toString(36) + '-' + (seq++).toString(36),
    accountId: c.id, amountCents: Math.round(c.avg * rnd(0.2, 1.8)), currency: 'BRL',
    merchantId: pick(MERCHANTS), mcc: '5411', channel, country: 'BR',
    lat: geo ? c.city[1] : null, lon: geo ? c.city[2] : null,
    deviceId: channel === 'POS' ? null : c.device, ts: Date.now(), ...over,
  };
}

// ---------- pipeline ----------
function handle(t) {
  const r = detector.process(t);
  stats.events++;
  recent.push(performance.now());
  latencies.push(r.ms); if (latencies.length > 2000) latencies.shift();
  addStream(r);
  if (r.outcome === 'DUPLICATE') { stats.dup++; return r; }
  if (r.ev.degraded) stats.degraded++;
  for (const h of r.ev.hits) (hits[h.id] ??= { active: 0, shadow: 0 }).active++;
  for (const h of r.ev.shadowHits) (hits[h.id] ??= { active: 0, shadow: 0 }).shadow++;
  if (r.alert) consumeAlert(r.alert, r.ev);
  return r;
}

function consumeAlert(a, ev) {
  if (seenAlertIds.has(a.alertId)) { stats.dup++; toast(`Alerta ${a.alertId} repetido descartado pelo alertId`); return; }
  seenAlertIds.add(a.alertId);
  stats.alerts++; a.severity === 'HIGH' ? stats.high++ : stats.medium++;
  renderAlert(a, ev);
  if (a.notifyCustomer) notify(a);
}

function notify(a, fromRedrive = false) {
  const key = 'push-' + a.alertId;
  let status;
  if (sentPush.has(key)) status = 'DUPLICATE';
  else if ($('pushDown').checked) { status = 'DLQ'; if (!fromRedrive) { dlq.push(a); stats.dlq++; } }
  else if ((cooldownUntil.get(a.accountId) ?? 0) > Date.now()) { status = 'COOLDOWN'; stats.cooldown++; }
  else { status = 'SENT'; sentPush.add(key); cooldownUntil.set(a.accountId, Date.now() + 10 * 60_000); stats.push++; }
  const text = status === 'SENT'
    ? `Compra de ${money(a.amountCents)} em ${a.merchantId}. Foi você? Responda no app.`
    : { DLQ: 'Provedor indisponível: mensagem na DLQ', COOLDOWN: 'Em silêncio: conta já notificada há menos de 10 min', DUPLICATE: 'Já enviado (chave de idempotência)' }[status];
  prepend($('pushes'), `<li><b>${status}</b> · ${a.accountId} · ${hhmmss(Date.now())}<br>${text}</li>`, 60);
  return status;
}

// ---------- fluxo contínuo ----------
function tick() {
  const per = Number($('tps').value) / 10;
  const n = Math.floor(per) + (Math.random() < per % 1 ? 1 : 0);
  for (let i = 0; i < n; i++) handle(tx(customer('c-' + Math.floor(Math.random() * N_ACCOUNTS))));
}

function setRunning(on) {
  running = on;
  $('toggleRun').textContent = on ? 'Pausar fluxo' : 'Iniciar fluxo';
  clearInterval(timer);
  if (on) timer = setInterval(tick, 100);
}

// ---------- cenários ----------
const demo = () => customer('c-demo-' + Math.floor(Math.random() * 1e6));
const SCENARIOS = {
  rajada() {
    const c = demo();
    for (let i = 0; i < 8; i++) setTimeout(() => { lastScenarioTx = tx(c, { channel: 'APP', amountCents: 4990 }); handle(lastScenarioTx); }, i * 380);
    return 'Mesma conta, 8 compras pequenas em 3 segundos';
  },
  viagem() {
    const c = demo();
    handle(tx(c, { channel: 'POS', amountCents: 12000 }));
    setTimeout(() => {
      lastScenarioTx = tx(c, { channel: 'POS', country: 'PT', currency: 'EUR', lat: 38.72, lon: -9.14, amountCents: c.avg * 7, merchantId: 'loja-lisboa' });
      handle(lastScenarioTx);
    }, 1200);
    return `Compra em ${c.city[0]} e, 1 s depois, em Lisboa`;
  },
  risco() {
    const c = demo();
    lastScenarioTx = tx(c, { channel: 'ECOMMERCE', country: 'XA', amountCents: 250000, merchantId: 'loja-exterior' });
    handle(lastScenarioTx);
    return 'Compra online num país da lista de risco';
  },
  perfil() {
    const c = demo();
    lastScenarioTx = tx(c, { channel: 'APP', amountCents: 780000, merchantId: 'eletronicos-max' });
    handle(lastScenarioTx);
    return `R$ 7.800 para quem gasta em média ${money(c.avg)}`;
  },
  madrugada() {
    const c = demo();
    lastScenarioTx = tx(c, { channel: 'APP', deviceId: 'dev-desconhecido-' + seq, amountCents: 250000, ts: todayAt(3) });
    handle(lastScenarioTx);
    return 'Celular nunca visto, 3h da manhã, R$ 2.500';
  },
  pix() {
    const c = demo();
    lastScenarioTx = tx(c, { channel: 'PIX', amountCents: 450000, ts: todayAt(2) });
    const r = handle(lastScenarioTx);
    return r.ev?.shadowHits.length ? 'Regra em sombra disparou: mediu, mas não alertou' : 'Pix de madrugada enviado';
  },
  repetir() {
    if (!lastScenarioTx) return 'Rode um cenário antes';
    const r = handle({ ...lastScenarioTx });
    return r.outcome === 'DUPLICATE' ? 'Mesmo eventId: barrado pela idempotência, sem novo alerta' : 'Reprocessado (idempotência indisponível); o alertId evita alerta duplicado';
  },
};

function todayAt(h) {
  const now = new Date();
  const local = new Date(now.toLocaleString('en-US', { timeZone: 'America/Sao_Paulo' }));
  return now.getTime() - (local.getHours() - h) * 3_600_000 - local.getMinutes() * 60_000;
}

// ---------- regras ----------
function applyRuleSet(raw, why) {
  const parsed = parseRuleSet(raw);
  if (parsed.version <= detector.ruleSet.version) throw new InvalidRuleSet(`versão ${parsed.version} não é maior que a atual (${detector.ruleSet.version})`);
  detector.ruleSet = parsed; // troca atômica: o próximo evento já usa a versão nova
  rawRuleSet = structuredClone(raw);
  renderRules(); $('ruleJson').value = JSON.stringify(rawRuleSet, null, 2);
  toast(`Regras v${parsed.version} publicadas${why ? ': ' + why : ''}`);
}

function setMode(ruleId, mode) {
  const next = structuredClone(rawRuleSet);
  next.version = detector.ruleSet.version + 1;
  next.rules.find((r) => r.id === ruleId).mode = mode;
  applyRuleSet(next, `${ruleId} → ${mode}`);
  document.querySelector(`tr[data-rule="${ruleId}"]`)?.classList.add('flash');
}

function renderRules() {
  const rs = detector.ruleSet;
  $('ruleVersion').textContent = 'regras v' + rs.version;
  $('thresholds').textContent = `Alerta a partir de ${rs.alertThreshold} pontos; grave (com push ao cliente) a partir de ${rs.highSeverityThreshold}.`;
  $('rulesBody').innerHTML = rs.rules.map((r) => `
    <tr data-rule="${r.id}">
      <td>${r.id}<small>${esc(r.description)}</small></td>
      <td>${r.weight}</td>
      <td><select data-id="${r.id}">${['ACTIVE', 'SHADOW', 'DISABLED'].map((m) => `<option ${m === r.mode ? 'selected' : ''} value="${m}">${{ ACTIVE: 'ativa', SHADOW: 'sombra', DISABLED: 'desligada' }[m]}</option>`).join('')}</select></td>
      <td class="num" id="hits-${r.id}">0</td>
    </tr>`).join('');
  updateHits();
}

function updateHits() {
  for (const r of detector.ruleSet.rules) {
    const el = $('hits-' + r.id); if (!el) continue;
    const h = hits[r.id] ?? { active: 0, shadow: 0 };
    el.innerHTML = h.active + (h.shadow ? ` <span class="tag shadow">+${h.shadow} sombra</span>` : '');
  }
}

// ---------- render ----------
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

function prepend(list, html, max) {
  list.querySelector('.empty')?.remove();
  list.insertAdjacentHTML('afterbegin', html);
  while (list.children.length > max) list.lastElementChild.remove();
}

function renderAlert(a, ev) {
  const sev = a.severity === 'HIGH' ? 'grave' : 'médio';
  const hitsHtml = a.hits.map((h) => `<span class="hit"><b>+${h.weight}</b> ${esc(h.description)}</span>`).join('');
  const und = ev.undetermined.length ? `<div class="meta">Indeterminadas (sem contexto): ${ev.undetermined.join(', ')}</div>` : '';
  prepend($('alerts'), `
    <li class="alert ${a.severity}">
      <div class="row1">
        <span class="who">${money(a.amountCents)} · ${esc(a.merchantId)}</span>
        <span><span class="tag ${a.severity}">${sev} · ${a.score}</span>${a.degraded ? '<span class="tag deg">degradado</span>' : ''}${a.notifyCustomer ? '<span class="tag">push</span>' : ''}</span>
      </div>
      <div class="meta">${a.accountId} · ${a.channel} · ${a.country} · ${hhmmss(a.ts)} · regras v${a.ruleSetVersion} · ${a.alertId}</div>
      <div class="hits">${hitsHtml}</div>${und}
    </li>`, 80);
}

function addStream(r) {
  const t = r.tx;
  const out = r.outcome === 'ALERTED' ? `ALERTA ${r.ev.score}` : r.outcome === 'DUPLICATE' ? 'DUPLICADO' : `ok ${r.ev.score}`;
  prepend($('stream'), `<li>${hhmmss(t.ts)} ${t.accountId.padEnd(14)} ${t.channel.padEnd(9)} ${money(t.amountCents).padStart(12)} → ${out}${r.ev?.degraded ? ' (degradado)' : ''}</li>`, 40);
}

function renderStats() {
  const now = performance.now();
  while (recent.length && recent[0] < now - 1000) recent.shift();
  $('mEvents').textContent = stats.events.toLocaleString('pt-BR');
  $('mRate').textContent = recent.length + '/s';
  $('mAlerts').textContent = stats.alerts.toLocaleString('pt-BR');
  $('mSev').textContent = `${stats.medium} médios · ${stats.high} graves`;
  if (latencies.length) {
    const s = [...latencies].sort((a, b) => a - b);
    const p99 = s[Math.min(s.length - 1, Math.floor(s.length * 0.99))];
    $('mP99').textContent = p99 < 0.1 ? '< 0,1 ms' : p99.toFixed(1).replace('.', ',') + ' ms';
  }
  $('mDegraded').textContent = stats.degraded.toLocaleString('pt-BR');
  $('mDup').textContent = stats.dup;
  $('mPush').textContent = stats.push;
  $('mPushSub').textContent = `${stats.cooldown} em silêncio · ${dlq.length} na DLQ`;
  updateHits();
}

let toastTimer;
function toast(msg) {
  let el = document.querySelector('.toast');
  if (!el) { el = document.createElement('div'); el.className = 'toast'; document.body.append(el); }
  el.textContent = msg; el.classList.add('show');
  clearTimeout(toastTimer); toastTimer = setTimeout(() => el.classList.remove('show'), 2600);
}

// ---------- eventos da UI ----------
$('toggleRun').onclick = () => setRunning(!running);
$('tps').oninput = (e) => { $('tpsValue').textContent = e.target.value; };
$('redisDown').onchange = (e) => {
  detector.store.down = e.target.checked;
  $('redisStatus').textContent = e.target.checked ? 'modo degradado' : 'contexto ok';
  $('redisStatus').className = 'pill ' + (e.target.checked ? 'warn' : 'ok');
  toast(e.target.checked ? 'Redis fora: regras com estado ficam indeterminadas, o fluxo continua' : 'Redis de volta');
};
$('pushDown').onchange = (e) => toast(e.target.checked ? 'Provedor de push fora: alertas internos seguem normais' : 'Provedor de volta: reprocesse a DLQ');
$('redrive').onclick = () => {
  if ($('pushDown').checked) return toast('Provedor ainda fora');
  const items = dlq.splice(0); items.forEach((a) => notify(a, true));
  toast(items.length ? `${items.length} mensagem(ns) reprocessada(s)` : 'DLQ vazia');
};
$('reset').onclick = () => location.reload();
document.querySelectorAll('[data-scenario]').forEach((b) => { b.onclick = () => toast(SCENARIOS[b.dataset.scenario]()); });
document.querySelectorAll('.tab').forEach((t) => {
  t.onclick = () => {
    document.querySelectorAll('.tab, .tabpane').forEach((x) => x.classList.remove('active'));
    t.classList.add('active'); $('tab-' + t.dataset.tab).classList.add('active');
  };
});
$('rulesBody').onchange = (e) => { if (e.target.matches('select')) setMode(e.target.dataset.id, e.target.value); };

const editorMsg = (text, ok) => { $('editorMsg').textContent = text; $('editorMsg').className = 'msg ' + (ok ? 'ok' : 'err'); };
$('validate').onclick = () => {
  try { const p = parseRuleSet($('ruleJson').value); editorMsg(`Válido: versão ${p.version}, ${p.rules.length} regras`, true); }
  catch (e) { editorMsg(e.message, false); }
};
$('publish').onclick = () => {
  try { applyRuleSet(JSON.parse($('ruleJson').value)); editorMsg('Publicado. O próximo evento já usa esta versão.', true); }
  catch (e) { editorMsg((e instanceof InvalidRuleSet ? '' : 'JSON malformado: ') + e.message + '\nA versão em uso não mudou.', false); }
};
$('loadV2').onclick = () => {
  const v = structuredClone(RULESET_V2); v.version = Math.max(v.version, detector.ruleSet.version + 1);
  $('ruleJson').value = JSON.stringify(v, null, 2);
  editorMsg('Exemplo carregado: valor-alto mais baixo, pix-madrugada ativa e uma regra nova em sombra. Valide e publique.', true);
};
$('loadCurrent').onclick = () => { $('ruleJson').value = JSON.stringify(rawRuleSet, null, 2); editorMsg('', true); };

renderRules();
$('ruleJson').value = JSON.stringify(rawRuleSet, null, 2);
setInterval(renderStats, 250);
