package com.hopa.spaces

/** A bill splitter with a settlement list; no model call is needed. */
object SplitBillTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#0f1117">
        <title>Bill Splitter</title>
        <style>
          :root{--bg:#0f1117;--panel:#171b24;--line:rgba(255,255,255,.10);--text:#f4f1ea;--muted:#9aa3b2;--accent:#4fd1a5;--danger:#ff7a6b}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 14px calc(20px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,460px);display:flex;flex-direction:column;gap:12px}
          h1{margin:0;font-size:26px;letter-spacing:-.02em}
          .sub{margin:4px 0 0;color:var(--muted);font-size:13px;line-height:1.4}
          .row{display:flex;gap:8px}
          input{flex:1;min-width:0;min-height:52px;border:1px solid var(--line);border-radius:14px;background:var(--panel);color:var(--text);font:inherit;font-size:16px;padding:0 14px}
          input:focus{outline:2px solid var(--accent);outline-offset:-1px}
          .add{min-height:52px;padding:0 20px;border:0;border-radius:14px;background:var(--accent);color:#062018;font:700 16px ui-sans-serif,system-ui,sans-serif}
          .stats{display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
          .stat{background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:8px 4px;text-align:center}
          .stat b{display:block;font-size:17px;font-variant-numeric:tabular-nums}
          .stat span{display:block;color:var(--muted);font-size:10px;letter-spacing:.08em;text-transform:uppercase;margin-top:2px}
          .list{display:flex;flex-direction:column;gap:8px}
          .person{display:flex;align-items:center;gap:10px;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:12px 12px 12px 14px}
          .person span.name{flex:1;font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
          .person span.paid{font-variant-numeric:tabular-nums;color:var(--accent);font-weight:700}
          .person button{border:0;background:none;color:var(--danger);font-size:19px;padding:6px 8px}
          .empty{border:1px dashed var(--line);border-radius:14px;padding:24px 16px;text-align:center;color:var(--muted);font-size:13px}
          h2{margin:6px 0 0;font-size:12px;letter-spacing:.08em;text-transform:uppercase;color:var(--muted)}
          .settle{display:flex;flex-direction:column;gap:6px}
          .settle div{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:11px 14px;font-size:14px}
          .reset{min-height:50px;border:1px solid var(--line);border-radius:14px;background:none;color:var(--muted);font:600 14px ui-sans-serif,system-ui,sans-serif}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Bill Splitter</h1>
            <p class="sub">Add who paid what. Everyone pays the same share, and HOPA works out who owes whom.</p>
          </header>
          <div class="row">
            <input id="name" placeholder="Name" autocomplete="off" maxlength="24">
            <input id="paid" type="number" inputmode="decimal" placeholder="Paid" min="0" step="0.01">
          </div>
          <div class="row">
            <button class="add" id="add" style="flex:1">Add</button>
          </div>
          <div class="stats">
            <div class="stat"><b id="total">0.00</b><span>Total</span></div>
            <div class="stat"><b id="people">0</b><span>People</span></div>
            <div class="stat"><b id="each">0.00</b><span>Each</span></div>
          </div>
          <div class="list" id="list"></div>
          <h2 id="settleTitle" style="display:none">Who owes whom</h2>
          <div class="settle" id="settle"></div>
          <button class="reset" id="reset">Clear everyone</button>
        </div>
        <script>
        (function () {
          var KEY = 'hopa-bill-splitter';
          var people = [];
          try { people = JSON.parse(localStorage.getItem(KEY) || '[]') || []; } catch (e) { people = []; }
          var list = document.getElementById('list');
          var settle = document.getElementById('settle');
          var settleTitle = document.getElementById('settleTitle');

          function money(n) { return (Math.round(n * 100) / 100).toFixed(2); }
          function save() {
            try { localStorage.setItem(KEY, JSON.stringify(people)); } catch (e) {}
          }
          function total() {
            var sum = 0;
            people.forEach(function (p) { sum += Number(p.paid) || 0; });
            return sum;
          }
          function settlement() {
            if (!people.length) return [];
            var share = total() / people.length;
            var debtors = [];
            var creditors = [];
            people.forEach(function (p) {
              var balance = (Number(p.paid) || 0) - share;
              if (balance < -0.005) debtors.push({ name: p.name, amount: -balance });
              if (balance > 0.005) creditors.push({ name: p.name, amount: balance });
            });
            debtors.sort(function (a, b) { return b.amount - a.amount; });
            creditors.sort(function (a, b) { return b.amount - a.amount; });
            var out = [];
            var i = 0;
            var j = 0;
            while (i < debtors.length && j < creditors.length) {
              var pay = Math.min(debtors[i].amount, creditors[j].amount);
              if (pay > 0.005) {
                out.push(debtors[i].name + ' pays ' + creditors[j].name + ' ' + money(pay));
              }
              debtors[i].amount -= pay;
              creditors[j].amount -= pay;
              if (debtors[i].amount <= 0.005) i++;
              if (creditors[j].amount <= 0.005) j++;
            }
            return out;
          }
          function render() {
            list.innerHTML = '';
            if (!people.length) {
              var empty = document.createElement('div');
              empty.className = 'empty';
              empty.textContent = 'Nobody added yet. Put in a name and what they paid.';
              list.appendChild(empty);
            }
            people.forEach(function (person, index) {
              var row = document.createElement('div');
              row.className = 'person';
              var name = document.createElement('span');
              name.className = 'name';
              name.textContent = person.name;
              var paid = document.createElement('span');
              paid.className = 'paid';
              paid.textContent = money(Number(person.paid) || 0);
              var remove = document.createElement('button');
              remove.type = 'button';
              remove.textContent = '×';
              remove.setAttribute('aria-label', 'Remove ' + person.name);
              remove.addEventListener('click', function () {
                people.splice(index, 1);
                save();
                render();
              });
              row.appendChild(name);
              row.appendChild(paid);
              row.appendChild(remove);
              list.appendChild(row);
            });
            var sum = total();
            document.getElementById('total').textContent = money(sum);
            document.getElementById('people').textContent = String(people.length);
            document.getElementById('each').textContent = people.length ? money(sum / people.length) : '0.00';
            settle.innerHTML = '';
            var lines = settlement();
            settleTitle.style.display = lines.length ? 'block' : 'none';
            lines.forEach(function (line) {
              var item = document.createElement('div');
              item.textContent = line;
              settle.appendChild(item);
            });
          }
          function add() {
            var nameInput = document.getElementById('name');
            var paidInput = document.getElementById('paid');
            var name = nameInput.value.trim();
            var paid = parseFloat(paidInput.value);
            if (!name) { nameInput.focus(); return; }
            if (isNaN(paid) || paid < 0) { paidInput.focus(); return; }
            people.push({ name: name, paid: paid });
            nameInput.value = '';
            paidInput.value = '';
            save();
            render();
            nameInput.focus();
          }
          document.getElementById('add').addEventListener('click', add);
          document.getElementById('reset').addEventListener('click', function () {
            if (!people.length) return;
            people = [];
            save();
            render();
          });
          document.getElementById('paid').addEventListener('keydown', function (event) {
            if (event.key === 'Enter') add();
          });
          render();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
