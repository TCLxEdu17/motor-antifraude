# Interface de demonstração

Página estática (HTML, CSS e JavaScript, sem build) que roda o motor de regras no navegador, com a mesma DSL e a mesma semântica do `fraud-core`: lógica de três valores, score por pesos, modo sombra, kill switch, idempotência por `eventId`, `alertId` determinístico, modo degradado e janela de silêncio do push.

Kafka e Redis são simulados em memória. A interface serve para mostrar o comportamento; a solução completa está no restante do repositório.

## Rodar localmente

```bash
cd web && python3 -m http.server 8080   # abrir http://localhost:8080
```

(Precisa de um servidor: módulos JavaScript não carregam por `file://`.)

## Publicar na Vercel

**Pelo site:** New Project → importar o repositório → *Root Directory* = `web` → *Framework Preset* = Other → Deploy. Sem comando de build.

**Pela CLI:**

```bash
npm i -g vercel
cd web && vercel --prod
```

## Roteiro de demonstração (3 minutos)

1. **Iniciar fluxo** a 40 eventos/s: tudo limpo, avaliação abaixo de 1 ms.
2. **Deslocamento impossível**: alerta grave, push ao cliente, regras explicadas no card.
3. **Rajada**: alertas médios a partir da 6ª compra.
4. **Reenviar último evento**: barrado pela idempotência.
5. Marcar **Redis fora** e rodar cenários: fluxo segue, alertas marcados como degradados.
6. Aba **Regras**: desligar `valor-alto` → versão nova publicada na hora (kill switch).
7. Aba **Editar sem deploy**: carregar o exemplo v2, publicar; depois tentar um JSON inválido e mostrar o erro com o caminho.
8. Marcar **Provedor de push fora**, gerar um alerta grave, desmarcar e **Reprocessar DLQ**.
