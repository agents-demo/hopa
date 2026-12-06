package com.hopa.spaces

/** A complete, known-good tic-tac-toe page; no model call is needed. */
object TicTacToeTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#0d0f14">
        <title>Tic-Tac-Toe</title>
        <style>
          :root{--bg:#0d0f14;--panel:#171a23;--line:rgba(255,255,255,.10);--text:#f2f0ea;--muted:#9aa0ad;--x:#6fb3ff;--o:#ff9a62;--ok:#74d3a2}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 14px calc(14px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,440px);display:flex;flex-direction:column;gap:12px;min-height:calc(100vh - 28px)}
          header{text-align:center;padding-top:2px}
          h1{margin:0;font-size:28px;letter-spacing:-.03em}
          .sub{margin:6px 0 0;color:var(--muted);font-size:13px;line-height:1.35}
          .status{min-height:26px;text-align:center;font-size:16px;font-weight:700;color:var(--ok)}
          .board{width:100%;max-width:360px;margin:0 auto;display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
          .cell{aspect-ratio:1;border:1px solid var(--line);border-radius:16px;background:var(--panel);color:var(--text);font:800 42px/1 ui-sans-serif,system-ui,sans-serif;display:grid;place-items:center;padding:0;touch-action:manipulation}
          .cell:active{transform:scale(.98)}
          .cell[data-mark="X"]{color:var(--x)}
          .cell[data-mark="O"]{color:var(--o)}
          .cell:disabled{opacity:1}
          .actions{display:flex;gap:8px}
          .actions button{flex:1;min-height:54px;border:0;border-radius:16px;font:700 15px ui-sans-serif,system-ui,sans-serif;color:#17181a;background:var(--text);touch-action:manipulation}
          .actions button:active{transform:scale(.99)}
          .stats{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;margin-top:2px}
          .stat{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:8px 4px;text-align:center}
          .stat b{display:block;font-size:18px;font-variant-numeric:tabular-nums}
          .stat span{display:block;color:var(--muted);font-size:10px;letter-spacing:.08em;text-transform:uppercase;margin-top:2px}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Tic-Tac-Toe</h1>
            <p class="sub">Tap a square. You are X, HOPA is O. Three in a row wins.</p>
          </header>
          <div class="status" id="status">Your turn</div>
          <div class="board" id="board">
            <button class="cell" data-i="0"></button><button class="cell" data-i="1"></button><button class="cell" data-i="2"></button>
            <button class="cell" data-i="3"></button><button class="cell" data-i="4"></button><button class="cell" data-i="5"></button>
            <button class="cell" data-i="6"></button><button class="cell" data-i="7"></button><button class="cell" data-i="8"></button>
          </div>
          <div class="actions"><button id="restart">Restart</button></div>
          <div class="stats">
            <div class="stat"><b id="wins">0</b><span>Wins</span></div>
            <div class="stat"><b id="draws">0</b><span>Draws</span></div>
            <div class="stat"><b id="losses">0</b><span>Losses</span></div>
          </div>
        </div>
        <script>
        (function () {
          var cells = Array.prototype.slice.call(document.querySelectorAll('.cell'));
          var status = document.getElementById('status');
          var board = ['', '', '', '', '', '', '', '', ''];
          var over = false;
          var lines = [[0,1,2],[3,4,5],[6,7,8],[0,3,6],[1,4,7],[2,5,8],[0,4,8],[2,4,6]];
          var stats = { wins: 0, draws: 0, losses: 0 };
          try { stats = JSON.parse(localStorage.getItem('hopa-tic-tac-toe') || 'null') || stats; } catch (e) {}

          function winner(mark) {
            return lines.some(function (line) {
              return line.every(function (i) { return board[i] === mark; });
            });
          }
          function full() { return board.every(function (v) { return v !== ''; }); }
          function paint() {
            cells.forEach(function (cell, i) {
              cell.textContent = board[i];
              cell.setAttribute('data-mark', board[i] || '');
              cell.disabled = over || board[i] !== '';
            });
          }
          function saveStats() {
            document.getElementById('wins').textContent = stats.wins;
            document.getElementById('draws').textContent = stats.draws;
            document.getElementById('losses').textContent = stats.losses;
            try { localStorage.setItem('hopa-tic-tac-toe', JSON.stringify(stats)); } catch (e) {}
          }
          function finish(mark) {
            over = true;
            if (mark === 'X') { stats.wins++; status.textContent = 'You win'; }
            else if (mark === 'O') { stats.losses++; status.textContent = 'HOPA wins'; }
            else { stats.draws++; status.textContent = 'Draw'; }
            saveStats();
            paint();
          }
          function aiMove() {
            var i;
            for (i = 0; i < 9; i++) {
              if (!board[i]) { board[i] = 'O'; if (winner('O')) { board[i] = ''; return i; } board[i] = ''; }
            }
            for (i = 0; i < 9; i++) {
              if (!board[i]) { board[i] = 'X'; if (winner('X')) { board[i] = ''; return i; } board[i] = ''; }
            }
            if (!board[4]) return 4;
            var empty = [];
            for (i = 0; i < 9; i++) if (!board[i]) empty.push(i);
            return empty[Math.floor(Math.random() * empty.length)];
          }
          function move(i) {
            if (over || board[i]) return;
            board[i] = 'X';
            paint();
            if (winner('X')) { finish('X'); return; }
            if (full()) { finish(''); return; }
            status.textContent = 'HOPA is thinking...';
            setTimeout(function () {
              var j = aiMove();
              board[j] = 'O';
              paint();
              if (winner('O')) { finish('O'); return; }
              if (full()) { finish(''); return; }
              status.textContent = 'Your turn';
            }, 260);
          }
          function reset() {
            board = ['', '', '', '', '', '', '', '', ''];
            over = false;
            status.textContent = 'Your turn';
            paint();
            saveStats();
          }
          cells.forEach(function (cell, i) {
            cell.addEventListener('click', function () { move(i); });
          });
          document.getElementById('restart').addEventListener('click', reset);
          reset();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
