package com.hopa.spaces

/** A Monday-to-Sunday habit grid; no model call is needed. */
object HabitTrackerTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#0f1210">
        <title>Habit Tracker</title>
        <style>
          :root{--bg:#0f1210;--panel:#171c19;--line:rgba(255,255,255,.10);--text:#f0f4f0;--muted:#93a396;--accent:#7ee2a8;--danger:#ff8f7a}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 12px calc(20px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,460px);display:flex;flex-direction:column;gap:12px}
          h1{margin:0;font-size:26px;letter-spacing:-.02em}
          .sub{margin:4px 0 0;color:var(--muted);font-size:13px;line-height:1.4}
          .row{display:flex;gap:8px}
          input{flex:1;min-width:0;min-height:52px;border:1px solid var(--line);border-radius:14px;background:var(--panel);color:var(--text);font:inherit;font-size:16px;padding:0 14px}
          input:focus{outline:2px solid var(--accent);outline-offset:-1px}
          .add{min-height:52px;padding:0 20px;border:0;border-radius:14px;background:var(--accent);color:#08200f;font:700 16px ui-sans-serif,system-ui,sans-serif}
          .week{display:grid;grid-template-columns:1fr repeat(7,30px) 26px;gap:4px;align-items:center;font-size:10px;color:var(--muted);text-transform:uppercase;letter-spacing:.04em}
          .week span{text-align:center}
          .habit{display:grid;grid-template-columns:1fr repeat(7,30px) 26px;gap:4px;align-items:center;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:10px 8px 10px 12px}
          .habit .name{font-size:14px;line-height:1.25;word-break:break-word;padding-right:4px}
          .day{width:30px;height:30px;border-radius:9px;border:1px solid var(--line);background:none;color:transparent;font-size:13px;font-weight:800;padding:0}
          .day.on{background:var(--accent);border-color:var(--accent);color:#08200f}
          .del{border:0;background:none;color:var(--danger);font-size:18px;padding:4px}
          .summary{display:flex;justify-content:space-between;align-items:center;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:12px 14px;font-size:14px}
          .summary b{color:var(--accent);font-size:17px}
          .empty{border:1px dashed var(--line);border-radius:14px;padding:22px 16px;text-align:center;color:var(--muted);font-size:13px}
          .hint{color:var(--muted);font-size:11.5px;line-height:1.45}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Habit Tracker</h1>
            <p class="sub">One tap per day. The week starts on Monday and resets itself.</p>
          </header>
          <div class="row">
            <input id="name" placeholder="New habit" autocomplete="off" maxlength="40">
            <button class="add" id="add">Add</button>
          </div>
          <div class="week" id="week"></div>
          <div id="habits" style="display:flex;flex-direction:column;gap:8px"></div>
          <div class="summary"><span>This week</span><b id="summary">0 / 0</b></div>
          <p class="hint">Days are saved per habit. Next Monday the grid is empty again.</p>
        </div>
        <script>
        (function () {
          var KEY = 'hopa-habits';
          var habits = [];
          try { habits = JSON.parse(localStorage.getItem(KEY) || '[]') || []; } catch (e) { habits = []; }
          var NAMES = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

          function iso(date) {
            var month = String(date.getMonth() + 1);
            if (month.length < 2) month = '0' + month;
            var day = String(date.getDate());
            if (day.length < 2) day = '0' + day;
            return date.getFullYear() + '-' + month + '-' + day;
          }
          function monday() {
            var now = new Date();
            now.setHours(0, 0, 0, 0);
            var shift = (now.getDay() + 6) % 7;
            now.setDate(now.getDate() - shift);
            return now;
          }
          function weekDates() {
            var start = monday();
            var out = [];
            for (var i = 0; i < 7; i++) {
              var date = new Date(start.getTime());
              date.setDate(start.getDate() + i);
              out.push(iso(date));
            }
            return out;
          }
          function save() {
            try { localStorage.setItem(KEY, JSON.stringify(habits)); } catch (e) {}
          }
          function render() {
            var dates = weekDates();
            var week = document.getElementById('week');
            week.innerHTML = '<span></span>';
            NAMES.forEach(function (label) {
              var cell = document.createElement('span');
              cell.textContent = label;
              week.appendChild(cell);
            });
            week.appendChild(document.createElement('span'));

            var box = document.getElementById('habits');
            box.innerHTML = '';
            if (!habits.length) {
              var empty = document.createElement('div');
              empty.className = 'empty';
              empty.textContent = 'No habits yet. Add one above, then tap the days you did it.';
              box.appendChild(empty);
            }
            var done = 0;
            habits.forEach(function (habit, index) {
              if (!Array.isArray(habit.days)) habit.days = [];
              var row = document.createElement('div');
              row.className = 'habit';
              var name = document.createElement('span');
              name.className = 'name';
              name.textContent = habit.name;
              row.appendChild(name);
              dates.forEach(function (date) {
                var on = habit.days.indexOf(date) >= 0;
                var button = document.createElement('button');
                button.type = 'button';
                button.className = 'day' + (on ? ' on' : '');
                button.textContent = on ? '✓' : '';
                button.setAttribute('aria-label', (on ? 'Unmark ' : 'Mark ') + habit.name + ' ' + date);
                button.addEventListener('click', function () {
                  var at = habit.days.indexOf(date);
                  if (at >= 0) habit.days.splice(at, 1); else habit.days.push(date);
                  save();
                  render();
                });
                row.appendChild(button);
                if (on) done++;
              });
              var del = document.createElement('button');
              del.type = 'button';
              del.className = 'del';
              del.textContent = '×';
              del.setAttribute('aria-label', 'Delete ' + habit.name);
              del.addEventListener('click', function () {
                habits.splice(index, 1);
                save();
                render();
              });
              row.appendChild(del);
              box.appendChild(row);
            });
            document.getElementById('summary').textContent =
              habits.length ? done + ' / ' + (habits.length * 7) : '0 / 0';
          }
          function add() {
            var input = document.getElementById('name');
            var value = input.value.trim();
            if (!value) { input.focus(); return; }
            habits.push({ name: value, days: [] });
            input.value = '';
            save();
            render();
            input.focus();
          }
          document.getElementById('add').addEventListener('click', add);
          document.getElementById('name').addEventListener('keydown', function (event) {
            if (event.key === 'Enter') add();
          });
          render();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
