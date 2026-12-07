package com.hopa.spaces

/** Compares two prices by unit; no model call is needed. */
object UnitPriceTemplate {
    fun render(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, maximum-scale=1">
        <meta name="theme-color" content="#0d1216">
        <title>Price per Unit</title>
        <style>
          :root{--bg:#0d1216;--panel:#151d23;--line:rgba(255,255,255,.10);--text:#eef4f6;--muted:#93a4ad;--accent:#4cc2ff;--ok:#6ee7a8;--bad:#ff9d8a}
          *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
          html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text);font-family:ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
          body{padding:calc(14px + env(safe-area-inset-top)) 14px calc(20px + env(safe-area-inset-bottom));display:flex;justify-content:center}
          .app{width:min(100%,460px);display:flex;flex-direction:column;gap:12px}
          h1{margin:0;font-size:26px;letter-spacing:-.02em}
          .sub{margin:4px 0 0;color:var(--muted);font-size:13px;line-height:1.4}
          .card{background:var(--panel);border:1px solid var(--line);border-radius:16px;padding:12px;display:flex;flex-direction:column;gap:8px}
          .card h2{margin:0;font-size:12px;letter-spacing:.08em;text-transform:uppercase;color:var(--muted)}
          .grid{display:grid;grid-template-columns:1fr 1fr;gap:8px}
          label{display:flex;flex-direction:column;gap:4px;font-size:11px;color:var(--muted)}
          input,select{min-height:50px;border:1px solid var(--line);border-radius:12px;background:#0f171c;color:var(--text);font:inherit;font-size:16px;padding:0 12px;width:100%}
          input:focus,select:focus{outline:2px solid var(--accent);outline-offset:-1px}
          .result{background:var(--panel);border:1px solid var(--line);border-radius:16px;padding:16px;text-align:center}
          .result .big{font-size:26px;font-weight:800;line-height:1.2}
          .result .line{color:var(--muted);font-size:13px;margin-top:6px;line-height:1.45}
          .result.cheap{border-color:var(--ok)}
          .muted{color:var(--muted);font-size:12px;text-align:center}
        </style>
        </head>
        <body>
        <div class="app">
          <header>
            <h1>Price per Unit</h1>
            <p class="sub">Two packs, same product: see which one is actually cheaper.</p>
          </header>
          <div class="card">
            <h2>Option A</h2>
            <div class="grid">
              <label>Price<input id="priceA" type="number" inputmode="decimal" min="0" step="0.01" placeholder="0.00"></label>
              <label>Amount<input id="sizeA" type="number" inputmode="decimal" min="0" step="1" placeholder="0"></label>
            </div>
            <label>Unit
              <select id="unitA">
                <option value="g">grams</option>
                <option value="ml">millilitres</option>
                <option value="pcs">pieces</option>
              </select>
            </label>
          </div>
          <div class="card">
            <h2>Option B</h2>
            <div class="grid">
              <label>Price<input id="priceB" type="number" inputmode="decimal" min="0" step="0.01" placeholder="0.00"></label>
              <label>Amount<input id="sizeB" type="number" inputmode="decimal" min="0" step="1" placeholder="0"></label>
            </div>
            <label>Unit
              <select id="unitB">
                <option value="g">grams</option>
                <option value="ml">millilitres</option>
                <option value="pcs">pieces</option>
              </select>
            </label>
          </div>
          <div class="result" id="result">
            <div class="big" id="answer">Fill both options</div>
            <div class="line" id="detail">The cheaper pack is highlighted here.</div>
          </div>
          <p class="muted">Nothing leaves this page.</p>
        </div>
        <script>
        (function () {
          var KEY = 'hopa-unit-price';
          var fields = ['priceA', 'sizeA', 'unitA', 'priceB', 'sizeB', 'unitB'];

          function read(id) { return document.getElementById(id).value; }
          function number(id) { return parseFloat(read(id)); }
          function save() {
            var data = {};
            fields.forEach(function (id) { data[id] = read(id); });
            try { localStorage.setItem(KEY, JSON.stringify(data)); } catch (e) {}
          }
          function restore() {
            try {
              var data = JSON.parse(localStorage.getItem(KEY) || 'null');
              if (!data) return;
              fields.forEach(function (id) {
                if (data[id] !== undefined) document.getElementById(id).value = data[id];
              });
            } catch (e) {}
          }
          function perUnit(price, size) {
            if (!(price > 0) || !(size > 0)) return null;
            return price / size;
          }
          function format(value) {
            if (value === null) return '—';
            if (value >= 1) return value.toFixed(2);
            return value.toFixed(4);
          }
          function unitLabel(id) {
            var unit = read(id);
            if (unit === 'ml') return 'ml';
            if (unit === 'pcs') return 'piece';
            return 'g';
          }
          function render() {
            var a = perUnit(number('priceA'), number('sizeA'));
            var b = perUnit(number('priceB'), number('sizeB'));
            var answer = document.getElementById('answer');
            var detail = document.getElementById('detail');
            var result = document.getElementById('result');
            result.className = 'result';
            if (a === null || b === null) {
              answer.textContent = 'Fill both options';
              detail.textContent = 'Add a price and an amount for A and B.';
              return;
            }
            var unitA = unitLabel('unitA');
            var unitB = unitLabel('unitB');
            if (unitA !== unitB) {
              answer.textContent = 'Different units';
              detail.textContent = 'A is priced per ' + unitA + ', B per ' + unitB + '. Pick the same unit to compare.';
              return;
            }
            var cheaper = a < b ? 'A' : (b < a ? 'B' : 'Both');
            var diff = Math.abs(a - b);
            var percent = (diff / Math.max(a, b)) * 100;
            if (a === b) {
              result.className = 'result cheap';
              answer.textContent = 'Same price per ' + unitA;
              detail.textContent = 'A and B cost ' + format(a) + ' per ' + unitA + '.';
              return;
            }
            result.className = 'result cheap';
            answer.textContent = 'Option ' + cheaper + ' is cheaper';
            detail.textContent =
              'A: ' + format(a) + ' per ' + unitA + ' · B: ' + format(b) + ' per ' + unitB +
              ' · ' + percent.toFixed(0) + '% cheaper per ' + unitA + '.';
          }
          fields.forEach(function (id) {
            var element = document.getElementById(id);
            element.addEventListener('input', function () { save(); render(); });
            element.addEventListener('change', function () { save(); render(); });
          });
          restore();
          render();
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
