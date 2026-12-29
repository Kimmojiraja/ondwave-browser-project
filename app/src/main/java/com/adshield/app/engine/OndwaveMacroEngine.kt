package com.adshield.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Teach-Once Browser Macro Engine (100% local, zero LLM/API cost).
 *
 * Records user interactions (clicks, non-password text inputs, scrolls) as resilient CSS
 * selectors in SharedPreferences so repetitive routines (attendance portals, bill downloads,
 * navigation flows) replay in one tap or voice command — automatically pausing on OTP or
 * CAPTCHA gates and NEVER persisting passwords.
 */
object OndwaveMacroEngine {

    private const val PREFS_NAME = "ondwave_macros_prefs"
    private const val KEY_MACROS_JSON = "recorded_macros_json"
    const val MAX_STEPS_PER_MACRO = 40
    const val MAX_MACROS = 30

    enum class StepType {
        CLICK,
        INPUT,
        SCROLL;

        companion object {
            fun fromName(raw: String?): StepType =
                values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CLICK
        }
    }

    data class MacroStep(
        val type: StepType,
        val selector: String = "",
        val label: String = "",
        val value: String = "",
        val scrollY: Int = 0,
        val isPassword: Boolean = false
    )

    data class BrowserMacro(
        val id: String = "mac_${UUID.randomUUID().toString().take(8)}",
        val name: String,
        val domain: String,
        val startUrl: String,
        val steps: List<MacroStep>,
        val runCount: Int = 0,
        val createdAtMs: Long = System.currentTimeMillis(),
        val lastRunAtMs: Long = 0L
    )

    fun parseRecordedStepJson(rawJson: String): MacroStep? {
        return runCatching {
            val o = JSONObject(rawJson.trim())
            val type = StepType.fromName(o.optString("type"))
            val isPassword = o.optBoolean("isPassword", false)
            MacroStep(
                type = type,
                selector = o.optString("selector", "").trim().take(220),
                label = o.optString("label", "").trim().take(60),
                value = if (isPassword) "" else o.optString("value", "").take(240),
                scrollY = o.optInt("scrollY", 0).coerceAtLeast(0),
                isPassword = isPassword
            )
        }.getOrNull()
    }

    /**
     * Finds a recorded macro matching a spoken/typed name (case-insensitive substring or exact).
     */
    fun findMatchingMacro(macros: List<BrowserMacro>, query: String): BrowserMacro? {
        val q = query.trim().lowercase()
        if (q.isBlank()) return null
        return macros.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: macros.firstOrNull { it.name.lowercase().contains(q) || q.contains(it.name.lowercase()) }
    }

    /**
     * Injects a lightweight event listener inside the live WebView that pushes user actions back
     * to Android via window.__ondwaveMacroBridge.onStep(json) or console marker __ONDWAVE_REC__:
     * (Uses console.log marker so zero new JavascriptInterface security surface is exposed!)
     */
    fun buildRecorderStartJs(): String = """
        (function(){
          if(window.__ondwaveRecActive) return 'already';
          window.__ondwaveRecActive = true;
          function cssEsc(s){ return String(s||'').replace(/([!"#$%&'()*+,.\/:;<=>?@[\\\]^`{|}~])/g,'\\$1'); }
          function pickSelector(el){
            if(!el || !el.tagName) return '';
            if(el.id) return '#'+cssEsc(el.id);
            var dt = el.getAttribute && (el.getAttribute('data-testid') || el.getAttribute('data-test'));
            if(dt) return el.tagName.toLowerCase()+'[data-testid="'+dt.replace(/"/g,'\\"')+'"]';
            var nm = el.getAttribute && el.getAttribute('name');
            if(nm) return el.tagName.toLowerCase()+'[name="'+nm.replace(/"/g,'\\"')+'"]';
            var al = el.getAttribute && el.getAttribute('aria-label');
            if(al) return el.tagName.toLowerCase()+'[aria-label="'+al.replace(/"/g,'\\"')+'"]';
            var parts = [];
            var cur = el;
            for(var i=0; i<4 && cur && cur.nodeType===1; i++){
              var seg = cur.tagName.toLowerCase();
              var p = cur.parentElement;
              if(p){
                var sibs = Array.from(p.children).filter(function(c){ return c.tagName===cur.tagName; });
                if(sibs.length>1) seg += ':nth-of-type('+(sibs.indexOf(cur)+1)+')';
              }
              parts.unshift(seg);
              if(p && p.id){ parts.unshift('#'+cssEsc(p.id)); break; }
              cur = p;
            }
            return parts.join(' > ');
          }
          function labelOf(el){
            var t = (el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('title'))) || el.innerText || el.value || el.tagName || '';
            return String(t).replace(/\s+/g,' ').trim().slice(0,48);
          }
          function emit(obj){
            try{ console.log('__ONDWAVE_REC__:' + JSON.stringify(obj)); }catch(_e){}
          }
          window.__ondwaveRecClick = function(e){
            if(!window.__ondwaveRecActive) return;
            var el = e.target && e.target.closest ? e.target.closest('a,button,input,select,[role="button"],[role="tab"],[onclick]') || e.target : e.target;
            if(!el) return;
            emit({type:'CLICK', selector:pickSelector(el), label:labelOf(el)});
          };
          window.__ondwaveRecChange = function(e){
            if(!window.__ondwaveRecActive) return;
            var el = e.target;
            if(!el || !/INPUT|TEXTAREA|SELECT/i.test(el.tagName)) return;
            var isPw = (el.type||'').toLowerCase() === 'password';
            emit({type:'INPUT', selector:pickSelector(el), label:labelOf(el), value:isPw?'':String(el.value||'').slice(0,180), isPassword:isPw});
          };
          var scrollTimer = null;
          window.__ondwaveRecScroll = function(){
            if(!window.__ondwaveRecActive) return;
            if(scrollTimer) clearTimeout(scrollTimer);
            scrollTimer = setTimeout(function(){
              emit({type:'SCROLL', scrollY:Math.round(window.scrollY||0), label:'Scroll'});
            }, 650);
          };
          document.addEventListener('click', window.__ondwaveRecClick, true);
          document.addEventListener('change', window.__ondwaveRecChange, true);
          window.addEventListener('scroll', window.__ondwaveRecScroll, {passive:true});
          return 'started';
        })();
    """.trimIndent()

    fun buildRecorderStopJs(): String = """
        (function(){
          window.__ondwaveRecActive = false;
          if(window.__ondwaveRecClick){ document.removeEventListener('click', window.__ondwaveRecClick, true); }
          if(window.__ondwaveRecChange){ document.removeEventListener('change', window.__ondwaveRecChange, true); }
          if(window.__ondwaveRecScroll){ window.removeEventListener('scroll', window.__ondwaveRecScroll); }
          return 'stopped';
        })();
    """.trimIndent()

    /**
     * Generates a single replay JS step with built-in OTP / CAPTCHA safety detection.
     * Returns JSON string: {status:"ok"|"paused_gate"|"not_found", reason:"..."}
     */
    fun buildReplayStepJs(step: MacroStep): String {
        if (step.isPassword) {
            return "(function(){return JSON.stringify({status:'paused_gate',reason:'Password field — enter it yourself to continue'});})();"
        }
        val selLit = JSONObject.quote(step.selector)
        val lblLit = JSONObject.quote(step.label)
        val valLit = JSONObject.quote(step.value)
        return when (step.type) {
            StepType.SCROLL -> """
                (function(){
                  window.scrollTo({top:${step.scrollY},behavior:'smooth'});
                  return JSON.stringify({status:'ok',reason:'Scrolled'});
                })();
            """.trimIndent()
            StepType.CLICK -> """
                (function(){
                  if(document.querySelector('iframe[src*="recaptcha"],iframe[src*="hcaptcha"],iframe[src*="challenges.cloudflare.com"],.g-recaptcha,.h-captcha,.cf-turnstile')){
                    return JSON.stringify({status:'paused_gate',reason:'Verification check detected — complete it to continue'});
                  }
                  var el = null;
                  var sel = $selLit;
                  if(sel){ try{ el = document.querySelector(sel); }catch(_e){} }
                  if(!el){
                    var lbl = ($lblLit||'').toLowerCase();
                    if(lbl){
                      var cands = Array.from(document.querySelectorAll('a,button,[role="button"],input[type="submit"],[role="tab"]'));
                      el = cands.find(function(c){
                        var t = ((c.innerText||c.value||c.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().toLowerCase());
                        return t && (t===lbl || t.indexOf(lbl)>=0);
                      }) || null;
                    }
                  }
                  if(!el) return JSON.stringify({status:'not_found',reason:'Element not found: '+$lblLit});
                  el.scrollIntoView({behavior:'smooth',block:'center'});
                  el.click();
                  return JSON.stringify({status:'ok',reason:'Clicked '+$lblLit});
                })();
            """.trimIndent()
            StepType.INPUT -> """
                (function(){
                  var sel = $selLit;
                  var el = null;
                  if(sel){ try{ el = document.querySelector(sel); }catch(_e){} }
                  if(!el) return JSON.stringify({status:'not_found',reason:'Input not found: '+$lblLit});
                  var nm = ((el.name||'')+' '+(el.id||'')+' '+(el.getAttribute('autocomplete')||'')).toLowerCase();
                  if((el.type||'').toLowerCase()==='password'){
                    return JSON.stringify({status:'paused_gate',reason:'Password field — enter it yourself'});
                  }
                  if(nm.indexOf('one-time-code')>=0 || /\botp\b/.test(nm)){
                    return JSON.stringify({status:'paused_gate',reason:'OTP field detected — enter the code yourself'});
                  }
                  el.focus();
                  var nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');
                  if(el.tagName==='INPUT' && nativeSetter && nativeSetter.set){
                    nativeSetter.set.call(el, $valLit);
                  } else {
                    el.value = $valLit;
                  }
                  el.dispatchEvent(new Event('input',{bubbles:true}));
                  el.dispatchEvent(new Event('change',{bubbles:true}));
                  return JSON.stringify({status:'ok',reason:'Filled '+$lblLit});
                })();
            """.trimIndent()
        }
    }

    // --- SharedPreferences Persistence ---

    fun loadMacros(context: Context): List<BrowserMacro> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MACROS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val stepsArr = o.optJSONArray("steps") ?: continue
                    val steps = buildList {
                        for (j in 0 until minOf(stepsArr.length(), MAX_STEPS_PER_MACRO)) {
                            val so = stepsArr.optJSONObject(j) ?: continue
                            val isPw = so.optBoolean("isPassword", false)
                            add(
                                MacroStep(
                                    type = StepType.fromName(so.optString("type")),
                                    selector = so.optString("selector", ""),
                                    label = so.optString("label", ""),
                                    value = if (isPw) "" else so.optString("value", ""),
                                    scrollY = so.optInt("scrollY", 0),
                                    isPassword = isPw
                                )
                            )
                        }
                    }
                    if (steps.isEmpty()) continue
                    add(
                        BrowserMacro(
                            id = o.optString("id", "mac_${UUID.randomUUID().toString().take(8)}"),
                            name = o.optString("name", "Recorded Macro"),
                            domain = o.optString("domain", ""),
                            startUrl = o.optString("startUrl", ""),
                            steps = steps,
                            runCount = o.optInt("runCount", 0).coerceAtLeast(0),
                            createdAtMs = o.optLong("createdAtMs", 0L),
                            lastRunAtMs = o.optLong("lastRunAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveMacros(context: Context, macros: List<BrowserMacro>) {
        val arr = JSONArray()
        macros.take(MAX_MACROS).forEach { m ->
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.name.take(48))
                put("domain", m.domain)
                put("startUrl", m.startUrl)
                put("runCount", m.runCount)
                put("createdAtMs", m.createdAtMs)
                put("lastRunAtMs", m.lastRunAtMs)
                put("steps", JSONArray().apply {
                    m.steps.take(MAX_STEPS_PER_MACRO).forEach { s ->
                        put(JSONObject().apply {
                            put("type", s.type.name)
                            put("selector", s.selector)
                            put("label", s.label)
                            put("value", if (s.isPassword) "" else s.value)
                            put("scrollY", s.scrollY)
                            put("isPassword", s.isPassword)
                        })
                    }
                })
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_MACROS_JSON, arr.toString())
            .apply()
    }

    fun recordMacroRun(context: Context, macroId: String, nowMs: Long = System.currentTimeMillis()) {
        val list = loadMacros(context)
        saveMacros(context, list.map { if (it.id == macroId) it.copy(runCount = it.runCount + 1, lastRunAtMs = nowMs) else it })
    }
}
