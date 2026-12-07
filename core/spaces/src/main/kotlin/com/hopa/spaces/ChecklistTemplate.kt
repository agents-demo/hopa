package com.hopa.spaces

/** A saved checklist for shopping, packing or chores; no model call is needed. */
object ChecklistTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#101015">
        <title>Quick List</title>
        <style>
          :root{--bg:#101015;--panel:#191920;--line:rgba(255,255,255,.10);--text:#f3f2ee;--muted:#9b9ca6;--accent:#5ee39b;--danger:#ff8080}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 14px calc(20px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,460px);display:flex;flex-direction:column;gap:12px}
          h1{margin:0;font-size:26px;letter-spacing:-.02em}
          .sub{margin:4px 0 0;color:var(--muted);font-size:13px;line-height:1.4}
          .row{display:flex;gap:8px}
          input{flex:1;min-width:0;min-height:52px;border:1px solid var(--line);border-radius:14px;background:var(--panel);color:var(--text);font:inherit;font-size:16px;padding:0 14px}
          input:focus{outline:2px solid var(--accent);outline-offset:-1px}
          .add{min-height:52px;padding:0 20px;border:0;border-radius:14px;background:var(--accent);color:#04200f;font:700 16px ui-sans-serif,system-ui,sans-serif}
          .counter{font-size:12px;color:var(--muted)}
          .list{display:flex;flex-direction:column;gap:8px}
          .item{display:flex;align-items:center;gap:12px;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:10px 12px}
          .item.done{opacity:.55}
          .item.done .text{text-decoration:line-through}
          .box{width:28px;height:28px;flex:none;border-radius:9px;border:2px solid var(--line);background:none;display:grid;place-items:center;color:#04200f;font-size:16px;font-weight:800}
          .item.done .box{background:var(--accent);border-color:var(--accent)}
          .text{flex:1;font-size:15px;line-height:1.3;word-break:break-word}
          .del{border:0;background:none;color:var(--danger);font-size:19px;padding:6px 8px}
          .empty{border:1px dashed var(--line);border-radius:14px;padding:24px 16px;text-align:center;color:var(--muted);font-size:13px}
          .clear{min-height:50px;border:1px solid var(--line);border-radius:14px;background:none;color:var(--muted);font:600 14px ui-sans-serif,system-ui,sans-serif}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Quick List</h1>
            <p class="sub">Add items and tick them off. The list is saved on this phone.</p>
          </header>
          <div class="row">
            <input id="text" placeholder="Add an item" autocomplete="off" maxlength="80">
            <button class="add" id="add">Add</button>
          </div>
          <div class="counter" id="counter"></div>
          <div class="list" id="list"></div>
          <button class="clear" id="clear">Clear done items</button>
        </div>
        <script>
        (function () {
          var KEY = 'hopa-quick-list';
          var items = [];
          try { items = JSON.parse(localStorage.getItem(KEY) || '[]') || []; } catch (e) { items = []; }
          var list = document.getElementById('list');
          var counter = document.getElementById('counter');

          function save() {
            try { localStorage.setItem(KEY, JSON.stringify(items)); } catch (e) {}
          }
          function render() {
            list.innerHTML = '';
            if (!items.length) {
              var empty = document.createElement('div');
              empty.className = 'empty';
              empty.textContent = 'Nothing here yet. Type an item above and tap Add.';
              list.appendChild(empty);
            }
            items.forEach(function (item, index) {
              var row = document.createElement('div');
              row.className = 'item' + (item.done ? ' done' : '');
              var box = document.createElement('button');
              box.type = 'button';
              box.className = 'box';
              box.textContent = item.done ? '✓' : '';
              box.setAttribute('aria-label', item.done ? 'Mark as not done' : 'Mark as done');
              box.addEventListener('click', function () {
                items[index].done = !items[index].done;
                save();
                render();
              });
              var text = document.createElement('span');
              text.className = 'text';
              text.textContent = item.text;
              var del = document.createElement('button');
              del.type = 'button';
              del.className = 'del';
              del.textContent = '×';
              del.setAttribute('aria-label', 'Delete ' + item.text);
              del.addEventListener('click', function () {
                items.splice(index, 1);
                save();
                render();
              });
              row.appendChild(box);
              row.appendChild(text);
              row.appendChild(del);
              list.appendChild(row);
            });
            var done = items.filter(function (item) { return item.done; }).length;
            counter.textContent = items.length ? done + ' of ' + items.length + ' done' : '';
          }
          function add() {
            var input = document.getElementById('text');
            var value = input.value.trim();
            if (!value) { input.focus(); return; }
            items.push({ text: value, done: false });
            input.value = '';
            save();
            render();
            input.focus();
          }
          document.getElementById('add').addEventListener('click', add);
          document.getElementById('text').addEventListener('keydown', function (event) {
            if (event.key === 'Enter') add();
          });
          document.getElementById('clear').addEventListener('click', function () {
            items = items.filter(function (item) { return !item.done; });
            save();
            render();
          });
          render();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
