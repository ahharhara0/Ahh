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
        function __abResolveAll(sel) {
          if (sel.indexOf('__ab_text__:') === 0) {
            var spec = JSON.parse(sel.slice(12));
            var target = (spec.text || '').trim();
            var all = Array.from(document.querySelectorAll('a,button,label,span,p,div,h1,h2,h3,h4,h5,h6,li,td,th,input,textarea'));
            return all.filter(function(el) {
              var txt = (el.innerText || el.textContent || el.value || '').trim();
              if (!txt) return false;
              return spec.exact ? (txt === target) : (txt.toLowerCase().indexOf(target.toLowerCase()) !== -1);
            });
          }
          if (sel.indexOf('__ab_role__:') === 0) {
            var spec = JSON.parse(sel.slice(12));
            var role = (spec.role || '').toLowerCase();
            var name = spec.name ? String(spec.name).toLowerCase() : null;
            var tagMap = {
              'button': 'button,input[type="button"],input[type="submit"],[role="button"]',
              'link': 'a[href],[role="link"]',
              'textbox': 'input:not([type="checkbox"]):not([type="radio"]):not([type="hidden"]),textarea,[role="textbox"]',
              'checkbox': 'input[type="checkbox"],[role="checkbox"]',
              'radio': 'input[type="radio"],[role="radio"]',
              'combobox': 'select,[role="combobox"]',
              'heading': 'h1,h2,h3,h4,h5,h6,[role="heading"]'
            };
            var css = tagMap[role] || ('[role="' + role + '"]');
            var els = Array.from(document.querySelectorAll(css));
            if (!name) return els;
            return els.filter(function(el) {
              var acc = (el.getAttribute('aria-label') || el.innerText || el.textContent || el.value || el.placeholder || '').trim().toLowerCase();
              return acc.indexOf(name) !== -1;
            });
          }
          if (sel.indexOf('__ab_label__:') === 0) {
            var spec = JSON.parse(sel.slice(13));
            var target = (spec.label || '').trim().toLowerCase();
            var out = [];
            var labels = Array.from(document.querySelectorAll('label'));
            labels.forEach(function(lbl) {
              var txt = (lbl.innerText || lbl.textContent || '').trim().toLowerCase();
              var match = spec.exact ? (txt === target) : (txt.indexOf(target) !== -1);
              if (match) {
                var forId = lbl.getAttribute('for');
                if (forId) {
                  var targetEl = document.getElementById(forId);
                  if (targetEl) out.push(targetEl);
                } else {
                  var nested = lbl.querySelector('input,textarea,select');
                  if (nested) out.push(nested);
                }
              }
            });
            Array.from(document.querySelectorAll('[aria-label],[placeholder]')).forEach(function(el) {
              var a = (el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').trim().toLowerCase();
              var match = spec.exact ? (a === target) : (a.indexOf(target) !== -1);
              if (match && out.indexOf(el) === -1) out.push(el);
            });
            return out;
          }
          return Array.from(document.querySelectorAll(sel));
        }
    """.trimIndent()

    fun queryState(selector: String, index: Int): String = """
        (function() {
          try {
            ${resolverHelper()}
            var els = __abResolveAll(${jsString(selector)});
            if (!els || els.length === 0) return JSON.stringify({count: 0, found: false});
            var el = els[$index];
            if (!el) return JSON.stringify({count: els.length, found: false});
            var style = window.getComputedStyle(el);
            var rect = el.getBoundingClientRect();
            var visible = style.display !== 'none' && style.visibility !== 'hidden' && parseFloat(style.opacity || '1') > 0 && (rect.width > 0 || rect.height > 0);
            var enabled = !el.disabled;
            return JSON.stringify({
              count: els.length,
              found: true,
              visible: visible,
              enabled: enabled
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
            return JSON.stringify({ok: true, value: {x: rect.left + rect.width / 2, y: rect.top + rect.height / 2}});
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
            var setter = proto && Object.getOwnPropertyDescriptor(proto, 'value')?.set;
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
            if (Boolean(el.checked) !== $checked) {
              el.click();
              if (Boolean(el.checked) !== $checked) {
                el.checked = $checked;
                el.dispatchEvent(new Event('input', {bubbles: true}));
                el.dispatchEvent(new Event('change', {bubbles: true}));
              }
            }
            return JSON.stringify({ok: true, value: Boolean(el.checked)});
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

    fun evalUserScript(script: String): String = """
        (function() {
          try {
            var __res = (function() { return ($script); })();
            if (__res === undefined) {
              __res = (function() { $script })();
            }
            return JSON.stringify({ok: true, value: __res === undefined ? null : __res});
          } catch (e) {
            return JSON.stringify({ok: false, errorType: "AutomationError", message: String(e)});
          }
        })();
    """.trimIndent()
}
