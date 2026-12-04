package com.example.automation

/**
 * Generates self-contained, host-evaluated JavaScript snippets for WebView DOM automation.
 * Supports CSS selectors as well as Playwright-style semantic locators
 * (__ab_text__:, __ab_role__:, __ab_label__:).
 * No @JavascriptInterface is exposed to web pages.
 */
object JsDomScripts {

    private fun jsString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch < ' ') {
                    append("\\u%04x".format(ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private fun resolverHelper(): String = """
        function __abCollectRoots(baseDoc) {
          var roots = [baseDoc];
          var idx = 0;
          while (idx < roots.length && roots.length < 32) {
            var r = roots[idx++];
            try {
              var all = r.querySelectorAll('*');
              for (var i = 0; i < all.length; i++) {
                if (all[i].shadowRoot && roots.indexOf(all[i].shadowRoot) === -1) {
                  roots.push(all[i].shadowRoot);
                }
              }
            } catch (ignored) {}
          }
          return roots;
        }
        function __abIsElVisible(el) {
          if (!el) return false;
          try {
            var style = window.getComputedStyle(el);
            var rect = el.getBoundingClientRect();
            return style.display !== 'none' && style.visibility !== 'hidden' && parseFloat(style.opacity || '1') > 0 && (rect.width > 0 || rect.height > 0);
          } catch (e) {
            return false;
          }
        }
        function __abSplitCommas(sel) {
          var parts = [], buf = '', depth = 0, quote = '';
          for (var i = 0; i < sel.length; i++) {
            var ch = sel[i];
            if (quote) {
              buf += ch;
              if (ch === quote && sel[i - 1] !== '\\') quote = '';
            } else if (ch === '"' || ch === "'") {
              quote = ch;
              buf += ch;
            } else if (ch === '(' || ch === '[') {
              depth++;
              buf += ch;
            } else if (ch === ')' || ch === ']') {
              if (depth > 0) depth--;
              buf += ch;
            } else if (ch === ',' && depth === 0) {
              if (buf.trim()) parts.push(buf.trim());
              buf = '';
            } else {
              buf += ch;
            }
          }
          if (buf.trim()) parts.push(buf.trim());
          return parts;
        }
        function __abStripPseudo(clause) {
          var reqVis = false;
          var textFilters = [];
          var out = clause;
          if (/:visible\b/.test(out)) {
            reqVis = true;
            out = out.replace(/:visible\b/g, '');
          }
          var re = /:(?:has-text|text)\(\s*(?:"((?:\\.|[^"\\])*)"|'((?:\\.|[^'\\])*)'|([^)]+))\s*\)/g;
          out = out.replace(re, function(_, dq, sq, bare) {
            var raw = dq !== undefined ? dq : (sq !== undefined ? sq : bare);
            textFilters.push(raw.replace(/\\"/g, '"').replace(/\\'/g, "'").trim());
            return '';
          });
          out = out.replace(/\s+/g, ' ').trim();
          if (!out || /^[>+~]$/.test(out)) out = '*';
          return { css: out, reqVis: reqVis, textFilters: textFilters };
        }
        function __abQueryCssClause(rootNode, clause) {
          var parsed = __abStripPseudo(clause);
          var roots = (rootNode.nodeType === 9) ? __abCollectRoots(rootNode) : [rootNode];
          var matched = [];
          for (var rIdx = 0; rIdx < roots.length; rIdx++) {
            var r = roots[rIdx];
            var found = [];
            try {
              found = Array.from(r.querySelectorAll(parsed.css));
            } catch (err) {
              found = [];
            }
            for (var i = 0; i < found.length; i++) {
              var el = found[i];
              if (parsed.reqVis && !__abIsElVisible(el)) continue;
              if (parsed.textFilters.length > 0) {
                var txt = (el.innerText || el.textContent || el.value || '').toLowerCase();
                var ok = parsed.textFilters.every(function(tf) {
                  return txt.indexOf(tf.toLowerCase()) !== -1;
                });
                if (!ok) continue;
              }
              if (matched.indexOf(el) === -1) matched.push(el);
            }
          }
          return matched;
        }
        function __abResolveInRoot(sel, rootNode) {
          var base = rootNode || document;
          if (sel.indexOf('__ab_frame__:') === 0) {
            var fspec = JSON.parse(sel.slice(13));
            var curDoc = base.nodeType === 9 ? base : (base.ownerDocument || document);
            var frames = fspec.frames || [];
            for (var fi = 0; fi < frames.length; fi++) {
              var fEls = __abResolveInRoot(frames[fi], curDoc);
              var frameEl = fEls && fEls[0];
              if (!frameEl) return [];
              var nextDoc = null;
              try { nextDoc = frameEl.contentDocument || (frameEl.contentWindow && frameEl.contentWindow.document); } catch (secErr) { nextDoc = null; }
              if (!nextDoc) return [];
              curDoc = nextDoc;
            }
            return __abResolveInRoot(fspec.target, curDoc);
          }
          if (sel.indexOf('__ab_chain__:') === 0) {
            var steps = JSON.parse(sel.slice(13));
            var currentNodes = [base];
            for (var si = 0; si < steps.length; si++) {
              var nextNodes = [];
              for (var ni = 0; ni < currentNodes.length; ni++) {
                var res = __abResolveInRoot(steps[si], currentNodes[ni]);
                for (var ri = 0; ri < res.length; ri++) {
                  if (nextNodes.indexOf(res[ri]) === -1) nextNodes.push(res[ri]);
                }
              }
              currentNodes = nextNodes;
              if (currentNodes.length === 0) return [];
            }
            return currentNodes;
          }
          if (sel.indexOf('__ab_text__:') === 0) {
            var spec = JSON.parse(sel.slice(12));
            var target = (spec.text || '').trim();
            var roots = (base.nodeType === 9) ? __abCollectRoots(base) : [base];
            var out = [];
            roots.forEach(function(r) {
              Array.from(r.querySelectorAll('a,button,label,span,p,div,h1,h2,h3,h4,h5,h6,li,td,th,input,textarea')).forEach(function(el) {
                var txt = (el.innerText || el.textContent || el.value || '').trim();
                if (!txt) return;
                var ok = spec.exact ? (txt === target) : (txt.toLowerCase().indexOf(target.toLowerCase()) !== -1);
                if (ok && out.indexOf(el) === -1) out.push(el);
              });
            });
            return out;
          }
          if (sel.indexOf('__ab_role__:') === 0) {
            var spec = JSON.parse(sel.slice(12));
            var role = (spec.role || '').toLowerCase();
            var name = spec.name !== undefined && spec.name !== null ? String(spec.name).trim() : null;
            var exact = Boolean(spec.exact);
            var tagMap = {
              'button': 'button,input[type="button"],input[type="submit"],[role="button"]',
              'link': 'a[href],[role="link"]',
              'textbox': 'input:not([type="checkbox"]):not([type="radio"]):not([type="hidden"]),textarea,[role="textbox"]',
              'checkbox': 'input[type="checkbox"],[role="checkbox"]',
              'radio': 'input[type="radio"],[role="radio"]',
              'combobox': 'select,[role="combobox"]',
              'heading': 'h1,h2,h3,h4,h5,h6,[role="heading"]',
              'group': '[role="group"],fieldset'
            };
            var css = tagMap[role] || ('[role="' + role + '"]');
            var roots = (base.nodeType === 9) ? __abCollectRoots(base) : [base];
            var els = [];
            roots.forEach(function(r) {
              Array.from(r.querySelectorAll(css)).forEach(function(el) {
                if (els.indexOf(el) === -1) els.push(el);
              });
            });
            if (!name) return els;
            return els.filter(function(el) {
              var acc = (el.getAttribute('aria-label') || el.innerText || el.textContent || el.value || el.placeholder || '').replace(/\s+/g, ' ').trim();
              return exact ? (acc === name) : (acc.toLowerCase().indexOf(name.toLowerCase()) !== -1);
            });
          }
          if (sel.indexOf('__ab_label__:') === 0) {
            var spec = JSON.parse(sel.slice(13));
            var target = (spec.label || '').trim().toLowerCase();
            var docRef = base.nodeType === 9 ? base : (base.ownerDocument || document);
            var out = [];
            Array.from(base.querySelectorAll('label')).forEach(function(lbl) {
              var txt = (lbl.innerText || lbl.textContent || '').trim().toLowerCase();
              var match = spec.exact ? (txt === target) : (txt.indexOf(target) !== -1);
              if (match) {
                var forId = lbl.getAttribute('for');
                if (forId) {
                  var targetEl = docRef.getElementById(forId);
                  if (targetEl && out.indexOf(targetEl) === -1) out.push(targetEl);
                } else {
                  var nested = lbl.querySelector('input,textarea,select');
                  if (nested && out.indexOf(nested) === -1) out.push(nested);
                }
              }
            });
            Array.from(base.querySelectorAll('[aria-label],[placeholder]')).forEach(function(el) {
              var a = (el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').trim().toLowerCase();
              var match = spec.exact ? (a === target) : (a.indexOf(target) !== -1);
              if (match && out.indexOf(el) === -1) out.push(el);
            });
            return out;
          }
          var clauses = __abSplitCommas(sel);
          if (clauses.length === 0) return [];
          var combined = [];
          for (var ci = 0; ci < clauses.length; ci++) {
            var partMatches = __abQueryCssClause(base, clauses[ci]);
            for (var pi = 0; pi < partMatches.length; pi++) {
              if (combined.indexOf(partMatches[pi]) === -1) combined.push(partMatches[pi]);
            }
          }
          return combined;
        }
        function __abResolveAll(sel) {
          return __abResolveInRoot(sel, document);
        }
    """.trimIndent()

    fun queryState(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            if (!els || els.length === 0) return JSON.stringify({count: 0, found: false, checked: false});
            var el = els[$index];
            if (!el) return JSON.stringify({count: els.length, found: false, checked: false});
            var visible = __abIsElVisible(el);
            var enabled = !el.disabled && el.getAttribute('aria-disabled') !== 'true';
            var checked = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
            return JSON.stringify({
              count: els.length,
              found: true,
              visible: visible,
              enabled: enabled,
              checked: checked
            });
          } catch (e) {
            return JSON.stringify({error: String(e)});
          }
        })();
    """.trimIndent()

    fun elementCenter(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            var rect = el.getBoundingClientRect();
            return JSON.stringify({
              ok: true,
              value: {
                x: rect.left + rect.width / 2,
                y: rect.top + rect.height / 2,
                vw: window.innerWidth || document.documentElement.clientWidth || 0,
                vh: window.innerHeight || document.documentElement.clientHeight || 0
              }
            });
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun boundingBox(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: true, value: null});
            var rect = el.getBoundingClientRect();
            return JSON.stringify({ok: true, value: {x: rect.left, y: rect.top, width: rect.width, height: rect.height}});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun scrollIntoView(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "nearest"});
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun inputValue(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            return JSON.stringify({ok: true, value: el.value !== undefined && el.value !== null ? String(el.value) : ""});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun click(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            if (typeof el.focus === 'function') el.focus();
            el.click();
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun fill(selector: String, index: Int, value: String): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            if (typeof el.focus === 'function') el.focus();
            var val = ${jsString(value)};
            var proto = Object.getPrototypeOf(el);
            var desc = proto && Object.getOwnPropertyDescriptor(proto, 'value');
            var setter = desc && desc.set;
            if (el._valueTracker && typeof el._valueTracker.setValue === 'function') {
              el._valueTracker.setValue(el.value === val ? '' : String(el.value || ''));
            }
            if (setter) {
              setter.call(el, val);
            } else {
              el.value = val;
            }
            el.dispatchEvent(new Event('input', {bubbles: true}));
            el.dispatchEvent(new Event('change', {bubbles: true}));
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun selectOption(selector: String, index: Int, value: String): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Select element not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            var target = ${jsString(value)};
            var matched = null;
            for (var i = 0; i < el.options.length; i++) {
              var opt = el.options[i];
              if (opt.value === target || opt.text.trim() === target) {
                el.selectedIndex = i;
                matched = opt.value;
                break;
              }
            }
            if (matched === null) {
              return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Option not found: " + target});
            }
            el.dispatchEvent(new Event('input', {bubbles: true}));
            el.dispatchEvent(new Event('change', {bubbles: true}));
            return JSON.stringify({ok: true, value: matched});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun setChecked(selector: String, index: Int, checked: Boolean): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Checkbox/radio not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            var isCurChecked = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
            if (isCurChecked !== $checked) {
              el.click();
              var afterClick = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
              if (afterClick !== $checked && 'checked' in el) {
                el.checked = $checked;
                el.dispatchEvent(new Event('input', {bubbles: true}));
                el.dispatchEvent(new Event('change', {bubbles: true}));
              }
            }
            var finalChecked = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
            return JSON.stringify({ok: true, value: finalChecked});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun textContent(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            return JSON.stringify({ok: true, value: el.textContent});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun innerText(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            return JSON.stringify({ok: true, value: el.innerText});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun getAttribute(selector: String, index: Int, attrName: String): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            return JSON.stringify({ok: true, value: el.getAttribute(${jsString(attrName)})});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun allTextContents(selector: String): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var out = [];
            for (var i = 0; i < els.length; i++) {
              out.push(els[i].textContent || "");
            }
            return JSON.stringify({ok: true, value: out});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun pageContent(): String = """
        (function() {
          try {
            return JSON.stringify({ok: true, value: document.documentElement.outerHTML || ""});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun extractLinks(): String = """
        (function() {
          try {
            var links = Array.from(document.querySelectorAll('a[href]')).slice(0, 200).map(function(a) {
              return {text: (a.innerText || a.textContent || '').trim(), href: a.href};
            });
            return JSON.stringify({ok: true, value: links});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun extractImages(): String = """
        (function() {
          try {
            var imgs = Array.from(document.querySelectorAll('img')).slice(0, 200).map(function(img) {
              return {alt: img.alt || '', src: img.currentSrc || img.src || ''};
            });
            return JSON.stringify({ok: true, value: imgs});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun scrollBy(x: Int, y: Int): String = """
        (function() {
          window.scrollBy($x, $y);
          return JSON.stringify({ok: true, value: true});
        })();
    """.trimIndent()

    fun pressKey(selector: String, index: Int, key: String): String = """
        (function() {
          try {
            var el = null;
            var sel = ${jsString(selector)};
            if (sel && sel.trim().length > 0) {
              ${resolverHelper()}
              var els = __abResolveAll(sel);
              el = els && els[$index];
              if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + sel});
              el.scrollIntoView({block: "center", inline: "center"});
              if (typeof el.focus === 'function') el.focus();
            } else {
              el = document.activeElement || document.body;
            }
            var k = ${jsString(key)};
            var codeMap = {
              "Enter": {code: "Enter", keyCode: 13},
              "Tab": {code: "Tab", keyCode: 9},
              "Escape": {code: "Escape", keyCode: 27},
              "Backspace": {code: "Backspace", keyCode: 8},
              "ArrowDown": {code: "ArrowDown", keyCode: 40},
              "ArrowUp": {code: "ArrowUp", keyCode: 38},
              "ArrowLeft": {code: "ArrowLeft", keyCode: 37},
              "ArrowRight": {code: "ArrowRight", keyCode: 39},
              "Space": {code: "Space", keyCode: 32},
              " ": {code: "Space", keyCode: 32}
            };
            var meta = codeMap[k] || {code: k, keyCode: k.length === 1 ? k.charCodeAt(0) : 0};
            var opts = {key: k, code: meta.code, keyCode: meta.keyCode, which: meta.keyCode, bubbles: true, cancelable: true};
            var notCancelled = el.dispatchEvent(new KeyboardEvent('keydown', opts));
            el.dispatchEvent(new KeyboardEvent('keypress', opts));
            el.dispatchEvent(new KeyboardEvent('keyup', opts));
            if (k === 'Enter' && notCancelled && el) {
              var tag = (el.tagName || '').toLowerCase();
              if (tag === 'button' || tag === 'a') {
                el.click();
              } else if (el.form) {
                if (typeof el.form.requestSubmit === 'function') {
                  el.form.requestSubmit();
                } else {
                  el.form.submit();
                }
              }
            }
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun hover(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            el.scrollIntoView({block: "center", inline: "center"});
            var rect = el.getBoundingClientRect();
            var cx = rect.left + rect.width / 2;
            var cy = rect.top + rect.height / 2;
            if (typeof PointerEvent !== 'undefined') {
              el.dispatchEvent(new PointerEvent('pointerover', {bubbles: true, clientX: cx, clientY: cy}));
              el.dispatchEvent(new PointerEvent('pointerenter', {bubbles: false, clientX: cx, clientY: cy}));
            }
            el.dispatchEvent(new MouseEvent('mouseover', {bubbles: true, clientX: cx, clientY: cy}));
            el.dispatchEvent(new MouseEvent('mouseenter', {bubbles: false, clientX: cx, clientY: cy}));
            el.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: cx, clientY: cy}));
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun clearInput(selector: String, index: Int): String = fill(selector, index, "")

    fun documentReadyState(): String = """
        (function() {
          try {
            return JSON.stringify({ok: true, value: document.readyState || "loading"});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun extractTables(): String = """
        (function() {
          try {
            var tables = Array.from(document.querySelectorAll('table')).slice(0, 25).map(function(tbl) {
              return Array.from(tbl.querySelectorAll('tr')).slice(0, 100).map(function(tr) {
                return Array.from(tr.querySelectorAll('th,td')).map(function(cell) {
                  return (cell.innerText || cell.textContent || '').trim();
                });
              });
            });
            return JSON.stringify({ok: true, value: tables});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun extractForms(): String = """
        (function() {
          try {
            var forms = Array.from(document.querySelectorAll('form')).slice(0, 25).map(function(form, idx) {
              var fields = Array.from(form.querySelectorAll('input,textarea,select,button')).slice(0, 50).map(function(f) {
                var ftype = (f.type || '').toLowerCase();
                var id = f.id || '';
                var name = f.getAttribute('name') || '';
                var sel = id ? ('#' + id) : (name ? (f.tagName.toLowerCase() + '[name="' + name.replace(/"/g, '\\"') + '"]') : f.tagName.toLowerCase());
                return {
                  tag: f.tagName.toLowerCase(),
                  type: ftype,
                  id: id,
                  name: name,
                  placeholder: f.getAttribute('placeholder') || '',
                  value: ftype === 'password' ? '***' : (f.value || ''),
                  selector: sel
                };
              });
              return {
                index: idx,
                id: form.id || '',
                name: form.getAttribute('name') || '',
                action: form.action || '',
                method: (form.method || 'GET').toUpperCase(),
                fields: fields
              };
            });
            return JSON.stringify({ok: true, value: forms});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun inspectInteractiveElements(): String = """
        (function() {
          try {
            var candidates = Array.from(document.querySelectorAll('input:not([type="hidden"]),textarea,select,button,a[href]'));
            var items = [];
            for (var i = 0; i < candidates.length && items.length < 30; i++) {
              var el = candidates[i];
              var style = window.getComputedStyle(el);
              var rect = el.getBoundingClientRect();
              if (style.display === 'none' || style.visibility === 'hidden' || (rect.width <= 0 && rect.height <= 0)) continue;
              var tag = el.tagName.toLowerCase();
              var type = (el.getAttribute('type') || '').toLowerCase();
              var id = el.id || '';
              var name = el.getAttribute('name') || '';
              var aria = el.getAttribute('aria-label') || '';
              var placeholder = el.getAttribute('placeholder') || '';
              var text = (el.innerText || el.textContent || el.value || '').trim().slice(0, 60);
              var selector = '';
              if (id && /^[A-Za-z_][A-Za-z0-9_-]*$/.test(id)) {
                selector = '#' + id;
              } else if (name) {
                selector = tag + '[name="' + name.replace(/"/g, '\\"') + '"]';
              } else if (aria) {
                selector = tag + '[aria-label="' + aria.replace(/"/g, '\\"') + '"]';
              } else if (type) {
                selector = tag + '[type="' + type.replace(/"/g, '\\"') + '"]';
              } else {
                selector = tag;
              }
              items.push({
                tag: tag,
                type: type,
                selector: selector,
                text: text,
                placeholder: placeholder,
                ariaLabel: aria
              });
            }
            return JSON.stringify({
              ok: true,
              value: {
                url: window.location.href || '',
                title: document.title || '',
                elements: items
              }
            });
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun getLocalStorage(): String = """
        (function() {
          try {
            var out = {};
            var len = Math.min(window.localStorage.length, 100);
            for (var i = 0; i < len; i++) {
              var k = window.localStorage.key(i);
              if (k !== null) {
                var v = window.localStorage.getItem(k);
                out[k] = v && v.length > 4096 ? v.slice(0, 4096) + "...(truncated)" : v;
              }
            }
            return JSON.stringify({ok: true, value: out});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun setLocalStorage(key: String, value: String): String = """
        (function() {
          try {
            window.localStorage.setItem(${jsString(key)}, ${jsString(value)});
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun evalUserScript(script: String): String = """
        (function() {
          function __abSafeJson(val) {
            try {
              return JSON.stringify({ok: true, value: val === undefined ? null : val});
            } catch (serErr) {
              return JSON.stringify({ok: true, value: String(val)});
            }
          }
          try {
            var __res = (function() { return ($script); })();
            if (typeof __res === 'function') {
              __res = __res();
            } else if (__res === undefined) {
              __res = (function() { $script })();
            }
            return __abSafeJson(__res);
          } catch (e) {
            try {
              var __stmt = (function() { $script })();
              return __abSafeJson(__stmt);
            } catch (e2) {
              return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e2)});
            }
          }
        })();
    """.trimIndent()

    fun evalOnElement(selector: String, index: Int, script: String, argJson: String = "null"): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            var el = els && els[$index];
            if (!el) return JSON.stringify({ok: false, errorType: "ElementNotFound", message: "Selector not found: " + ${jsString(selector)}});
            var __fn = ($script);
            var __res = (typeof __fn === 'function') ? __fn(el, $argJson) : __fn;
            try {
              return JSON.stringify({ok: true, value: __res === undefined ? null : __res});
            } catch (serErr) {
              return JSON.stringify({ok: true, value: String(__res)});
            }
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    fun mouseMove(x: Double, y: Double): String = """
        (function() {
          try {
            var target = document.elementFromPoint($x, $y) || document.body;
            if (target) {
              if (typeof PointerEvent !== 'undefined') {
                target.dispatchEvent(new PointerEvent('pointermove', {bubbles: true, clientX: $x, clientY: $y, pointerType: 'mouse'}));
              }
              target.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: $x, clientY: $y}));
            }
            return JSON.stringify({ok: true, value: true});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    /**
     * Inspects top-level frame element(s) matching the first frame selector so Kotlin can
     * determine whether contentDocument is same-origin or requires WebMessage routing to a
     * cross-origin iframe, plus the iframe's viewport offset for accurate touch taps.
     */
    fun inspectFrameTarget(frameSelector: String): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(frameSelector)});
            var el = els && els[0];
            if (!el) return JSON.stringify({ok: true, found: false});
            var rect = el.getBoundingClientRect();
            var sameOrigin = false;
            try {
              sameOrigin = Boolean(el.contentDocument && el.contentDocument.documentElement);
            } catch (e) {
              sameOrigin = false;
            }
            return JSON.stringify({
              ok: true,
              found: true,
              sameOrigin: sameOrigin,
              src: el.getAttribute('src') || el.src || '',
              title: el.getAttribute('title') || '',
              name: el.getAttribute('name') || '',
              rect: {
                left: rect.left,
                top: rect.top,
                width: rect.width,
                height: rect.height
              },
              vw: window.innerWidth || document.documentElement.clientWidth || 0,
              vh: window.innerHeight || document.documentElement.clientHeight || 0
            });
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()

    /**
     * Injected at document_start into EVERY frame (including cross-origin sandbox iframes)
     * via WebViewCompat.addDocumentStartJavaScript, communicating strictly with Kotlin over
     * WebViewCompat.addWebMessageListener ("__abFrameBus").
     */
    fun frameAgentScript(): String = """
        (function() {
          if (window.__abFrameAgentInstalled) return;
          window.__abFrameAgentInstalled = true;
          var bus = window.__abFrameBus;
          if (!bus || typeof bus.postMessage !== 'function') return;
          var fid = 'f_' + Math.random().toString(36).slice(2, 10) + '_' + Date.now();
          var isTop = (window === window.top);
          ${resolverHelper()}

          function announce() {
            try {
              bus.postMessage(JSON.stringify({
                type: 'ab_hello',
                frameId: fid,
                isTop: isTop,
                href: String(location.href || ''),
                title: String(document.title || '')
              }));
            } catch (ignored) {}
          }

          function handleAction(req) {
            var action = req.action;
            var sel = req.selector || '';
            var idx = Number(req.index || 0);
            if (action === 'queryState') {
              var els = __abResolveAll(sel);
              if (!els || els.length === 0) return {count: 0, found: false, checked: false};
              var el = els[idx];
              if (!el) return {count: els.length, found: false, checked: false};
              return {
                count: els.length,
                found: true,
                visible: __abIsElVisible(el),
                enabled: !el.disabled && el.getAttribute('aria-disabled') !== 'true',
                checked: Boolean(el.checked) || el.getAttribute('aria-checked') === 'true'
              };
            }
            if (action === 'elementCenter') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              var rect = el.getBoundingClientRect();
              return {ok: true, value: {x: rect.left + rect.width / 2, y: rect.top + rect.height / 2}};
            }
            if (action === 'boundingBox') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: true, value: null};
              var rect = el.getBoundingClientRect();
              return {ok: true, value: {x: rect.left, y: rect.top, width: rect.width, height: rect.height}};
            }
            if (action === 'scrollIntoView') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'nearest'});
              return {ok: true, value: true};
            }
            if (action === 'inputValue') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              return {ok: true, value: el.value !== undefined && el.value !== null ? String(el.value) : ''};
            }
            if (action === 'click') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              if (typeof el.focus === 'function') el.focus();
              el.click();
              return {ok: true, value: true};
            }
            if (action === 'fill') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              if (typeof el.focus === 'function') el.focus();
              var val = String(req.value || '');
              var proto = Object.getPrototypeOf(el);
              var desc = proto && Object.getOwnPropertyDescriptor(proto, 'value');
              var setter = desc && desc.set;
              if (el._valueTracker && typeof el._valueTracker.setValue === 'function') {
                el._valueTracker.setValue(el.value === val ? '' : String(el.value || ''));
              }
              if (setter) setter.call(el, val);
              else el.value = val;
              el.dispatchEvent(new Event('input', {bubbles: true}));
              el.dispatchEvent(new Event('change', {bubbles: true}));
              return {ok: true, value: true};
            }
            if (action === 'selectOption') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Select element not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              var target = String(req.value || '');
              var matched = null;
              for (var i = 0; i < el.options.length; i++) {
                var opt = el.options[i];
                if (opt.value === target || opt.text.trim() === target) {
                  el.selectedIndex = i;
                  matched = opt.value;
                  break;
                }
              }
              if (matched === null) return {ok: false, errorType: 'ElementNotFound', message: 'Option not found: ' + target};
              el.dispatchEvent(new Event('input', {bubbles: true}));
              el.dispatchEvent(new Event('change', {bubbles: true}));
              return {ok: true, value: matched};
            }
            if (action === 'setChecked') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Checkbox/radio not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              var want = Boolean(req.checked);
              var cur = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
              if (cur !== want) {
                el.click();
                var after = Boolean(el.checked) || el.getAttribute('aria-checked') === 'true';
                if (after !== want && 'checked' in el) {
                  el.checked = want;
                  el.dispatchEvent(new Event('input', {bubbles: true}));
                  el.dispatchEvent(new Event('change', {bubbles: true}));
                }
              }
              return {ok: true, value: Boolean(el.checked) || el.getAttribute('aria-checked') === 'true'};
            }
            if (action === 'textContent') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              return {ok: true, value: el.textContent};
            }
            if (action === 'innerText') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              return {ok: true, value: el.innerText};
            }
            if (action === 'getAttribute') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              return {ok: true, value: el.getAttribute(String(req.attrName || ''))};
            }
            if (action === 'allTextContents') {
              var els = __abResolveAll(sel);
              var out = [];
              for (var i = 0; i < els.length; i++) out.push(els[i].textContent || '');
              return {ok: true, value: out};
            }
            if (action === 'pressKey') {
              var el = null;
              if (sel && sel.trim().length > 0) {
                var els = __abResolveAll(sel);
                el = els && els[idx];
                if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
                el.scrollIntoView({block: 'center', inline: 'center'});
                if (typeof el.focus === 'function') el.focus();
              } else {
                el = document.activeElement || document.body;
              }
              var k = String(req.key || '');
              var opts = {key: k, code: k, bubbles: true, cancelable: true};
              el.dispatchEvent(new KeyboardEvent('keydown', opts));
              el.dispatchEvent(new KeyboardEvent('keypress', opts));
              el.dispatchEvent(new KeyboardEvent('keyup', opts));
              return {ok: true, value: true};
            }
            if (action === 'hover') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              el.scrollIntoView({block: 'center', inline: 'center'});
              var rect = el.getBoundingClientRect();
              var cx = rect.left + rect.width / 2, cy = rect.top + rect.height / 2;
              if (typeof PointerEvent !== 'undefined') {
                el.dispatchEvent(new PointerEvent('pointerover', {bubbles: true, clientX: cx, clientY: cy}));
                el.dispatchEvent(new PointerEvent('pointerenter', {bubbles: false, clientX: cx, clientY: cy}));
              }
              el.dispatchEvent(new MouseEvent('mouseover', {bubbles: true, clientX: cx, clientY: cy}));
              el.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: cx, clientY: cy}));
              return {ok: true, value: true};
            }
            if (action === 'mouseMove') {
              var mx = Number(req.x || 0), my = Number(req.y || 0);
              var target = document.elementFromPoint(mx, my) || document.body;
              if (target) {
                if (typeof PointerEvent !== 'undefined') {
                  target.dispatchEvent(new PointerEvent('pointermove', {bubbles: true, clientX: mx, clientY: my, pointerType: 'mouse'}));
                }
                target.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: mx, clientY: my}));
              }
              return {ok: true, value: true};
            }
            if (action === 'evalOnElement') {
              var els = __abResolveAll(sel);
              var el = els && els[idx];
              if (!el) return {ok: false, errorType: 'ElementNotFound', message: 'Selector not found: ' + sel};
              var fn = (0, eval)('(' + String(req.script || 'null') + ')');
              var arg = req.argJson ? JSON.parse(req.argJson) : null;
              var res = (typeof fn === 'function') ? fn(el, arg) : fn;
              return {ok: true, value: res === undefined ? null : res};
            }
            return {ok: false, errorType: 'AutomationError', message: 'Unsupported frame action: ' + action};
          }

          bus.onmessage = function(event) {
            var req;
            try { req = JSON.parse(event.data); } catch (e) { return; }
            if (!req || !req.reqId) return;
            var res;
            try {
              res = handleAction(req);
            } catch (err) {
              res = {ok: false, errorType: 'AutomationError', message: String(err)};
            }
            try {
              bus.postMessage(JSON.stringify({
                type: 'ab_reply',
                reqId: req.reqId,
                resultJson: JSON.stringify(res)
              }));
            } catch (serErr) {
              bus.postMessage(JSON.stringify({
                type: 'ab_reply',
                reqId: req.reqId,
                resultJson: JSON.stringify({ok: true, value: String(res && res.value !== undefined ? res.value : res)})
              }));
            }
          };

          announce();
          if (typeof window.addEventListener === 'function') {
            window.addEventListener('DOMContentLoaded', announce);
            window.addEventListener('load', announce);
          }
        })();
    """.trimIndent()
}
