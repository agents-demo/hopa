package com.hopa.spaces

/** A complete 60-second tap-the-mole game; no model call is needed. */
object TapAMoleTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#160b2b">
        <title>Mole Rush</title>
        <style>
          :root{--bg:#160b2b;--panel:#241243;--line:rgba(255,255,255,.12);--text:#f7f0ff;--muted:#b9a6d9;--accent:#ffd23f;--pink:#ff4fa3;--ok:#74d3a2}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 12px calc(14px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,440px);display:flex;flex-direction:column;gap:10px;min-height:calc(100vh - 28px)}
          header{text-align:center}
          h1{margin:0;font-size:30px;letter-spacing:.03em;color:var(--accent);text-shadow:0 0 18px rgba(255,210,63,.32)}
          .sub{margin:5px 0 0;color:#d9c8f2;font-size:12.5px;line-height:1.35}
          .stats{display:grid;grid-template-columns:repeat(4,1fr);gap:7px}
          .stat{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:7px 3px;text-align:center}
          .stat b{display:block;font-size:17px;font-variant-numeric:tabular-nums}
          .stat span{display:block;color:var(--muted);font-size:9px;letter-spacing:.09em;text-transform:uppercase;margin-top:2px}
          .field{position:relative;display:grid;grid-template-columns:repeat(3,1fr);gap:8px;background:linear-gradient(160deg,#241243,#1a0d31);border:1px solid var(--line);border-radius:22px;padding:10px;min-height:330px}
          .hole{aspect-ratio:1;border:1px solid rgba(255,255,255,.08);border-radius:16px;background:radial-gradient(circle at 50% 42%,#2d1854,#1a0d31 70%);color:transparent;font-size:34px;display:grid;place-items:center;padding:0;touch-action:manipulation}
          .hole.mole{color:var(--text);background:radial-gradient(circle at 50% 42%,#6b3b92,#2d1854 72%);box-shadow:inset 0 0 0 2px var(--accent)}
          .hole:active{transform:scale(.97)}
          .ready{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:8px;padding:20px;text-align:center;background:rgba(22,11,43,.88);border-radius:22px}
          .ready h2{margin:0;font-size:26px;color:var(--accent);letter-spacing:.02em}
          .ready p{margin:0;color:#e5d8f7;font-size:13px;line-height:1.4}
          .ready button{min-height:58px;min-width:180px;border:0;border-radius:18px;background:linear-gradient(180deg,#ffe36b,#ffc21f);color:#2a1700;font:800 19px ui-sans-serif,system-ui,sans-serif;box-shadow:0 7px 0 #b98600;touch-action:manipulation}
          .ready button:active{transform:translateY(2px);box-shadow:0 5px 0 #b98600}
          .actions button{width:100%;min-height:54px;border:0;border-radius:16px;background:var(--pink);color:#fff;font:800 16px ui-sans-serif,system-ui,sans-serif;touch-action:manipulation}
          .actions button:active{transform:scale(.99)}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>MOLE RUSH</h1>
            <p class="sub">Tap the moles before they duck away — chain hits to boost your combo.</p>
          </header>
          <div class="stats">
            <div class="stat"><b id="time">60</b><span>Time</span></div>
            <div class="stat"><b id="score">0</b><span>Score</span></div>
            <div class="stat"><b id="combo">x1</b><span>Combo</span></div>
            <div class="stat"><b id="best">0</b><span>Best</span></div>
          </div>
          <div class="field" id="field">
            <button class="hole" data-i="0"></button><button class="hole" data-i="1"></button><button class="hole" data-i="2"></button>
            <button class="hole" data-i="3"></button><button class="hole" data-i="4"></button><button class="hole" data-i="5"></button>
            <button class="hole" data-i="6"></button><button class="hole" data-i="7"></button><button class="hole" data-i="8"></button>
            <div class="ready" id="ready">
              <h2 id="readyTitle">READY?</h2>
              <p id="readyText">60 seconds. Tap fast. Missed taps break your combo.</p>
              <button id="start">START</button>
            </div>
          </div>
          <div class="actions"><button id="restart">RESTART</button></div>
        </div>
        <script>
        (function () {
          var holes = Array.prototype.slice.call(document.querySelectorAll('.hole'));
          var timeEl = document.getElementById('time');
          var scoreEl = document.getElementById('score');
          var comboEl = document.getElementById('combo');
          var bestEl = document.getElementById('best');
          var ready = document.getElementById('ready');
          var readyTitle = document.getElementById('readyTitle');
          var readyText = document.getElementById('readyText');
          var startButton = document.getElementById('start');
          var score = 0;
          var combo = 1;
          var left = 60;
          var active = -1;
          var running = false;
          var tick = null;
          var spawn = null;
          var hide = null;
          var best = 0;
          try { best = parseInt(localStorage.getItem('hopa-mole-rush') || '0', 10) || 0; } catch (e) {}
          bestEl.textContent = best;

          function clearMole() {
            if (active >= 0) holes[active].classList.remove('mole');
            holes.forEach(function (h) { h.textContent = ''; });
            active = -1;
          }
          function paint() {
            timeEl.textContent = left;
            scoreEl.textContent = score;
            comboEl.textContent = 'x' + combo;
          }
          function showReady(title, text, button) {
            clearMole();
            readyTitle.textContent = title;
            readyText.textContent = text;
            startButton.textContent = button;
            ready.style.display = 'flex';
          }
          function end() {
            running = false;
            if (tick) clearInterval(tick);
            if (spawn) clearInterval(spawn);
            if (hide) clearTimeout(hide);
            tick = spawn = hide = null;
            clearMole();
            if (score > best) {
              best = score;
              bestEl.textContent = best;
              try { localStorage.setItem('hopa-mole-rush', String(best)); } catch (e) {}
            }
            showReady('TIME!', 'Score ' + score + ' · best ' + best + '.', 'PLAY AGAIN');
          }
          function pop() {
            if (!running) return;
            if (hide) clearTimeout(hide);
            clearMole();
            active = Math.floor(Math.random() * holes.length);
            holes[active].textContent = '🐹';
            holes[active].classList.add('mole');
            hide = setTimeout(function () {
              if (running) {
                clearMole();
                combo = 1;
                comboEl.textContent = 'x' + combo;
              }
            }, 850);
          }
          function start() {
            if (running) return;
            score = 0;
            combo = 1;
            left = 60;
            running = true;
            ready.style.display = 'none';
            paint();
            tick = setInterval(function () {
              left--;
              if (left <= 0) { left = 0; paint(); end(); return; }
              paint();
            }, 1000);
            spawn = setInterval(pop, 700);
            pop();
          }
          function tap(i) {
            if (!running || i !== active) {
              combo = 1;
              comboEl.textContent = 'x' + combo;
              return;
            }
            score += combo * 10;
            combo = Math.min(9, combo + 1);
            if (hide) clearTimeout(hide);
            clearMole();
            paint();
          }
          holes.forEach(function (hole, i) {
            hole.addEventListener('click', function () { tap(i); });
          });
          startButton.addEventListener('click', start);
          document.getElementById('restart').addEventListener('click', function () {
            if (running) {
              running = false;
              if (tick) clearInterval(tick);
              if (spawn) clearInterval(spawn);
              if (hide) clearTimeout(hide);
              tick = spawn = hide = null;
            }
            score = 0;
            combo = 1;
            left = 60;
            paint();
            showReady('READY?', '60 seconds. Tap fast. Missed taps break your combo.', 'START');
          });
          showReady('READY?', '60 seconds. Tap fast. Missed taps break your combo.', 'START');
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
