package com.hopa.spaces

/** A focus timer that survives backgrounding; no model call is needed. */
object PomodoroTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#1a0f14">
        <title>Pomodoro</title>
        <style>
          :root{--bg:#1a0f14;--panel:#241419;--line:rgba(255,255,255,.10);--text:#fdf3f1;--muted:#c9a8ae;--accent:#ff6b6b;--ok:#6ee7a8}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 14px calc(20px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,440px);display:flex;flex-direction:column;gap:14px;align-items:stretch}
          h1{margin:0;font-size:26px;letter-spacing:-.02em}
          .sub{margin:4px 0 0;color:var(--muted);font-size:13px}
          .modes{display:flex;gap:8px}
          .mode{flex:1;min-height:48px;border:1px solid var(--line);border-radius:14px;background:none;color:var(--muted);font:600 14px ui-sans-serif,system-ui,sans-serif}
          .mode.active{background:rgba(255,107,107,.16);border-color:var(--accent);color:var(--text)}
          .clock{background:var(--panel);border:1px solid var(--line);border-radius:24px;padding:22px 16px;text-align:center}
          .time{font-size:68px;line-height:1;font-weight:800;font-variant-numeric:tabular-nums;letter-spacing:-.03em}
          .phase{margin-top:8px;color:var(--muted);font-size:12px;letter-spacing:.10em;text-transform:uppercase}
          .actions{display:flex;gap:10px;margin-top:16px}
          .actions button{flex:1;min-height:56px;border:0;border-radius:16px;font:700 16px ui-sans-serif,system-ui,sans-serif}
          .primary{background:var(--accent);color:#2a0707}
          .ghost{background:none;border:1px solid var(--line);color:var(--text)}
          .today{display:flex;align-items:center;justify-content:space-between;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:12px 14px;font-size:14px}
          .today b{font-size:17px;color:var(--ok);font-variant-numeric:tabular-nums}
          .hint{color:var(--muted);font-size:12px;line-height:1.45}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Pomodoro</h1>
            <p class="sub">25 minutes of focus, then a 5 minute break.</p>
          </header>
          <div class="modes">
            <button class="mode active" id="focusMode">Focus 25</button>
            <button class="mode" id="breakMode">Break 5</button>
          </div>
          <div class="clock">
            <div class="time" id="time">25:00</div>
            <div class="phase" id="phase">Ready to focus</div>
            <div class="actions">
              <button class="primary" id="toggle">Start</button>
              <button class="ghost" id="reset">Reset</button>
            </div>
          </div>
          <div class="today"><span>Sessions finished today</span><b id="sessions">0</b></div>
          <p class="hint">The timer keeps running if you leave the page, because it counts to a real end time.</p>
        </div>
        <script>
        (function () {
          var SESSIONS = 'hopa-pomodoro';
          var FOCUS_MS = 25 * 60 * 1000;
          var BREAK_MS = 5 * 60 * 1000;
          var mode = 'focus';
          var running = false;
          var endAt = 0;
          var left = FOCUS_MS;
          var ticker = null;
          var record = { date: '', count: 0 };
          try { record = JSON.parse(localStorage.getItem(SESSIONS) || 'null') || record; } catch (e) {}
          if (record.date !== today()) { record = { date: today(), count: 0 }; }

          function today() {
            var now = new Date();
            var month = String(now.getMonth() + 1);
            if (month.length < 2) month = '0' + month;
            var day = String(now.getDate());
            if (day.length < 2) day = '0' + day;
            return now.getFullYear() + '-' + month + '-' + day;
          }
          function save() {
            try { localStorage.setItem(SESSIONS, JSON.stringify(record)); } catch (e) {}
          }
          function duration() { return mode === 'focus' ? FOCUS_MS : BREAK_MS; }
          function format(ms) {
            var total = Math.max(0, Math.ceil(ms / 1000));
            var minutes = Math.floor(total / 60);
            var seconds = total % 60;
            return minutes + ':' + (seconds < 10 ? '0' + seconds : String(seconds));
          }
          function paint() {
            document.getElementById('time').textContent = format(left);
            document.getElementById('toggle').textContent = running ? 'Pause' : 'Start';
            document.getElementById('phase').textContent = running
              ? (mode === 'focus' ? 'Focusing' : 'On a break')
              : (mode === 'focus' ? 'Ready to focus' : 'Ready for a break');
            document.getElementById('sessions').textContent = String(record.count);
            document.getElementById('focusMode').className = 'mode' + (mode === 'focus' ? ' active' : '');
            document.getElementById('breakMode').className = 'mode' + (mode === 'break' ? ' active' : '');
          }
          function stop() {
            running = false;
            endAt = 0;
            if (ticker) { clearInterval(ticker); ticker = null; }
          }
          function complete() {
            stop();
            if (mode === 'focus') {
              if (record.date !== today()) record = { date: today(), count: 0 };
              record.count++;
              save();
            }
            mode = mode === 'focus' ? 'break' : 'focus';
            left = duration();
            paint();
          }
          function start() {
            running = true;
            endAt = Date.now() + left;
            ticker = setInterval(function () {
              left = endAt - Date.now();
              if (left <= 0) { left = 0; paint(); complete(); return; }
              paint();
            }, 250);
            paint();
          }
          function toggle() {
            if (running) {
              left = Math.max(0, endAt - Date.now());
              stop();
              paint();
            } else {
              start();
            }
          }
          function choose(next) {
            if (running) {
              left = Math.max(0, endAt - Date.now());
              stop();
            }
            mode = next;
            left = duration();
            paint();
          }
          document.getElementById('toggle').addEventListener('click', toggle);
          document.getElementById('reset').addEventListener('click', function () {
            stop();
            left = duration();
            paint();
          });
          document.getElementById('focusMode').addEventListener('click', function () { choose('focus'); });
          document.getElementById('breakMode').addEventListener('click', function () { choose('break'); });
          paint();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
