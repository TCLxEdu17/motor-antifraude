// Navegação da apresentação: setas, espaço, Home/End, #n na URL, N para notas, F para tela cheia.
const deck = document.querySelector('.deck');
const slides = [...document.querySelectorAll('.slide')];
const panel = document.getElementById('notesPanel');
const LABELS = ['Arquitetura', 'Idempotência', 'Integração', 'Regras', 'Segurança', 'SRE', 'Uso de IA'];
const STORE = 'motor-antifraude:entregaveis';

let done = new Set();
try { done = new Set(JSON.parse(localStorage.getItem(STORE) || '[]')); } catch { /* sem storage: só em memória */ }
const save = () => { try { localStorage.setItem(STORE, JSON.stringify([...done])); } catch { /* ignora */ } };

// Cabeçalho de cada slide: logo + os 7 entregáveis, acendendo os que o slide cobre.
for (const s of slides) {
  if (s.classList.contains('no-chrome')) continue;
  const covers = (s.dataset.covers || '').split(',').filter(Boolean).map(Number);
  const chrome = document.createElement('div');
  chrome.className = 'chrome';
  chrome.innerHTML = `<img src="itau-logo.png" alt="" width="23" height="22"><div class="deliv">${LABELS.map((l, i) =>
    `<span data-i="${i + 1}" class="${covers.includes(i + 1) ? 'on' : ''}">${i + 1} · ${l}</span>`).join('')}</div>`;
  s.prepend(chrome);
}

function paintDone() {
  document.querySelectorAll('.deliv span').forEach((el) => el.classList.toggle('done', done.has(Number(el.dataset.i))));
  document.querySelectorAll('.checklist li').forEach((li) => li.classList.toggle('done', done.has(Number(li.dataset.i))));
}
document.querySelectorAll('.checklist li').forEach((li) => {
  li.addEventListener('click', () => {
    const i = Number(li.dataset.i);
    done.has(i) ? done.delete(i) : done.add(i);
    save(); paintDone();
  });
});
document.getElementById('resetChecks')?.addEventListener('click', (e) => { e.preventDefault(); e.stopPropagation(); done.clear(); save(); paintDone(); });

let current = 0;
function show(n) {
  current = Math.max(0, Math.min(slides.length - 1, n));
  slides.forEach((s, i) => s.classList.toggle('active', i === current));
  document.querySelector('.progress i').style.width = `${((current + 1) / slides.length) * 100}%`;
  document.getElementById('count').textContent = `${current + 1} / ${slides.length}`;
  const notes = slides[current].querySelector('.notes');
  panel.innerHTML = `<h4>Notas · slide ${current + 1}</h4>${notes ? notes.innerHTML : '<p>Sem notas.</p>'}`;
  if (location.hash !== `#${current + 1}`) history.replaceState(null, '', `#${current + 1}`);
}

function fit() {
  const vw = window.innerWidth, vh = window.innerHeight - 56;
  const k = Math.min(vw / 1280, vh / 720) * 0.96;
  deck.style.transform = `scale(${k})`;
}

document.addEventListener('keydown', (e) => {
  if (e.target.closest('input, textarea')) return;
  if (['ArrowRight', 'PageDown', ' ', 'Enter'].includes(e.key)) { e.preventDefault(); show(current + 1); }
  else if (['ArrowLeft', 'PageUp', 'Backspace'].includes(e.key)) { e.preventDefault(); show(current - 1); }
  else if (e.key === 'Home') show(0);
  else if (e.key === 'End') show(slides.length - 1);
  else if (e.key.toLowerCase() === 'n') panel.classList.toggle('show');
  else if (e.key.toLowerCase() === 'f') document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen?.();
});
document.getElementById('prev').onclick = () => show(current - 1);
document.getElementById('next').onclick = () => show(current + 1);
document.getElementById('toggleNotes').onclick = () => panel.classList.toggle('show');
window.addEventListener('resize', fit);
window.addEventListener('hashchange', () => show(Number(location.hash.slice(1)) - 1 || 0));

fit();
paintDone();
show(Number(location.hash.slice(1)) - 1 || 0);
