package com.hopa.spaces

/** A complete emoji memory game with three levels; no model call is needed. */
object MemoryTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#101321">
        <title>Emoji Match</title>
        <style>
          :root{--bg:#101321;--panel:#181d31;--panel2:#202741;--line:rgba(255,255,255,.11);--text:#f3f1ff;--muted:#9aa3cf;--accent:#f0c24a;--ok:#74d3a2}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 12px calc(14px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,440px);display:flex;flex-direction:column;gap:10px;min-height:calc(100vh - 28px)}
          header{text-align:center}
          h1{margin:0;font-size:27px;letter-spacing:-.03em}
          .sub{margin:5px 0 0;color:var(--muted);font-size:12.5px}
          .levels{display:flex;gap:7px}
          .lvl{flex:1;min-height:54px;border:1px solid var(--line);border-radius:14px;background:rgba(255,255,255,.04);color:var(--text);font:inherit;font-size:12px;font-weight:700;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px;touch-action:manipulation}
          .lvl span{font-size:10px;color:var(--muted);font-weight:500}
          .lvl.active{background:#3d3517;border-color:var(--accent);color:#ffe28a}
          .lvl.active span{color:#f4d680}
          .stats{display:grid;grid-template-columns:repeat(3,1fr);gap:7px}
          .stat{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:7px 4px;text-align:center}
          .stat b{display:block;font-size:17px;font-variant-numeric:tabular-nums}
          .stat span{display:block;color:var(--muted);font-size:9px;letter-spacing:.09em;text-transform:uppercase;margin-top:2px}
          .board{display:grid;grid-template-columns:repeat(4,1fr);gap:7px;margin:2px 0}
          .card{position:relative;aspect-ratio:1;border:0;background:none;padding:0;perspective:600px;touch-action:manipulation}
          .inner{position:absolute;inset:0;display:block;transform-style:preserve-3d;transition:transform .32s cubic-bezier(.4,.1,.3,1)}
          .card.open .inner,.card.done .inner{transform:rotateY(180deg)}
          .face{position:absolute;inset:0;display:grid;place-items:center;border-radius:14px;backface-visibility:hidden;-webkit-backface-visibility:hidden;overflow:hidden}
          .back{background:linear-gradient(160deg,#3c4a94,#20264f);border:1px solid rgba(255,255,255,.14);color:#c9d2ff;font-size:22px;box-shadow:0 3px 0 rgba(0,0,0,.24)}
          .front{transform:rotateY(180deg);background:var(--panel2);border:1px solid var(--line);font-size:28px}
          .card.done .front{border-color:var(--ok);background:#172b26}
          .status{min-height:22px;text-align:center;font-size:13px;font-weight:650;color:var(--ok)}
          .actions button{width:100%;min-height:52px;border:0;border-radius:15px;font:700 15px ui-sans-serif,system-ui,sans-serif;color:#17181a;background:var(--text);touch-action:manipulation}
          .actions button:active{transform:scale(.99)}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Emoji Match</h1>
            <p class="sub">Flip two cards. Find every pair before the timer runs on.</p>
          </header>
          <div class="levels">
            <button class="lvl active" data-level="6">Easy<span>6 pairs</span></button>
            <button class="lvl" data-level="8">Medium<span>8 pairs</span></button>
            <button class="lvl" data-level="10">Hard<span>10 pairs</span></button>
          </div>
          <div class="stats">
            <div class="stat"><b id="moves">0</b><span>Moves</span></div>
            <div class="stat"><b id="time">0:00</b><span>Time</span></div>
            <div class="stat"><b id="best">—</b><span>Best</span></div>
          </div>
          <div class="board" id="board">
            <button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button>
            <button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button>
            <button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button><button class="card" disabled><span class="face back">✦</span></button>
          </div>
          <div class="status" id="status">Flip two cards</div>
          <div class="actions"><button id="restart">Restart</button></div>
        </div>
        <script>
        (function () {
          var EMOJI = ['🦄','🐸','🍕','🚀','🐙','🌈','🍩','🎈','🐱','⭐'];
          var board = document.getElementById('board');
          var status = document.getElementById('status');
          var movesEl = document.getElementById('moves');
          var timeEl = document.getElementById('time');
          var bestEl = document.getElementById('best');
          var level = 6;
          var open = [];
          var lock = false;
          var moves = 0;
          var seconds = 0;
          var timer = null;
          var started = false;
          var bests = {};
          try { bests = JSON.parse(localStorage.getItem('hopa-emoji-match') || '{}') || {}; } catch (e) {}

          function shuffle(items) {
            for (var i = items.length - 1; i > 0; i--) {
              var j = Math.floor(Math.random() * (i + 1));
              var t = items[i]; items[i] = items[j]; items[j] = t;
            }
            return items;
          }
          function format(n) { return Math.floor(n / 60) + ':' + ('0' + (n % 60)).slice(-2); }
          function saveBest() {
            if (bests[level] === undefined || moves < bests[level]) {
              bests[level] = moves;
              try { localStorage.setItem('hopa-emoji-match', JSON.stringify(bests)); } catch (e) {}
            }
            bestEl.textContent = bests[level] === undefined ? '—' : bests[level];
          }
          function stopTimer() { if (timer) { clearInterval(timer); timer = null; } }
          function startTimer() {
            if (started) return;
            started = true;
            timer = setInterval(function () {
              seconds++;
              timeEl.textContent = format(seconds);
            }, 1000);
          }
          function updateStats() {
            movesEl.textContent = moves;
            timeEl.textContent = format(seconds);
            bestEl.textContent = bests[level] === undefined ? '—' : bests[level];
          }
          function card(emoji) {
            var b = document.createElement('button');
            b.className = 'card';
            b.dataset.emoji = emoji;
            b.innerHTML = '<span class="inner"><span class="face back">✦</span><span class="face front">' + emoji + '</span></span>';
            b.addEventListener('click', function () { tap(b); });
            return b;
          }
          function reset() {
            stopTimer();
            board.innerHTML = '';
            open = [];
            lock = false;
            moves = 0;
            seconds = 0;
            started = false;
            status.textContent = 'Flip two cards';
            var deck = [];
            for (var i = 0; i < level; i++) {
              var e = EMOJI[i % EMOJI.length];
              deck.push(e); deck.push(e);
            }
            shuffle(deck);
            board.style.gridTemplateColumns = 'repeat(' + (level >= 10 ? 5 : 4) + ',1fr)';
            deck.forEach(function (emoji) { board.appendChild(card(emoji)); });
            updateStats();
          }
          function tap(b) {
            if (lock || b.classList.contains('open') || b.classList.contains('done')) return;
            startTimer();
            b.classList.add('open');
            open.push(b);
            if (open.length < 2) return;
            moves++;
            movesEl.textContent = moves;
            var first = open[0], second = open[1];
            if (first.dataset.emoji === second.dataset.emoji) {
              first.classList.add('done');
              second.classList.add('done');
              open = [];
              if (document.querySelectorAll('.card.done').length === level * 2) {
                stopTimer();
                saveBest();
                status.textContent = 'You matched every pair in ' + moves + ' moves';
              }
            } else {
              lock = true;
              setTimeout(function () {
                first.classList.remove('open');
                second.classList.remove('open');
                open = [];
                lock = false;
              }, 650);
            }
          }
          Array.prototype.slice.call(document.querySelectorAll('.lvl')).forEach(function (button) {
            button.addEventListener('click', function () {
              Array.prototype.slice.call(document.querySelectorAll('.lvl')).forEach(function (b) {
                b.classList.remove('active');
              });
              button.classList.add('active');
              level = parseInt(button.dataset.level, 10);
              reset();
            });
          });
          document.getElementById('restart').addEventListener('click', reset);
          reset();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
