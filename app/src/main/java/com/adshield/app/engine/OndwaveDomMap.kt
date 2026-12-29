package com.adshield.app.engine

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * Lightweight Perception Layer for ondwave Flows (Tier 1 Hybrid Agent).
 *
 * Extracts a compact numbered map of visible, interactive DOM elements on the active webpage
 * (~300–650 tokens, zero screenshots) and stamps each with data-ondwave-id so tool calls
 * hit the exact element the planner saw. Refuses to read or fill password/OTP/card inputs.
 */
object OndwaveDomMap {

    const val MAX_ELEMENTS = 45

    data class DomElement(
        val id: Int,
        val kind: String,
        val label: String,
        val hrefHint: String = "",
        val isSensitive: Boolean = false
    )

    data class PageSnapshot(
        val url: String = "",
        val title: String = "",
        val host: String = "",
        val scrollPercent: Int = 0,
        val videoState: String = "none",
        val videoSpeed: Double = 1.0,
        val hasPasswordField: Boolean = false,
        val hasOtpOrCaptcha: Boolean = false,
        val elements: List<DomElement> = emptyList()
    ) {
        fun toPromptText(): String = buildString {
            val cleanTitle = title.ifBlank { "Untitled" }.take(80)
            val cleanUrl = url.ifBlank { "about:blank" }.take(120)
            append("PAGE: ").append(cleanTitle)
                .append(" | ").append(cleanUrl)
                .append(" | scroll:").append(scrollPercent).append('%')
                .append(" | video:").append(videoState)
            if (videoState != "none") {
                append('@').append(videoSpeed).append('x')
            }
            if (hasPasswordField) append(" | has_password_field")
            if (hasOtpOrCaptcha) append(" | has_otp_or_captcha")
            append('\n')
            if (elements.isEmpty()) {
                append("ELEMENTS: (none visible)")
            } else {
                append("ELEMENTS:\n")
                elements.forEach { el ->
                    append('[').append(el.id).append("] ").append(el.kind)
                    append(" \"").append(el.label.replace('"', '\'').take(68)).append('"')
                    if (el.hrefHint.isNotBlank()) {
                        append(" -> ").append(el.hrefHint.take(40))
                    }
                    if (el.isSensitive) append(" [SENSITIVE]")
                    append('\n')
                }
            }
        }.trim()
    }

    /**
     * JS script that collects visible interactive elements, stamps data-ondwave-id,
     * and returns a compact JSON snapshot without leaking field values or passwords.
     */
    fun buildSnapshotJs(): String = """
        (function(){
          var old=document.querySelectorAll('[data-ondwave-id]');
          for(var o=0;o<old.length;o++) old[o].removeAttribute('data-ondwave-id');
          var sel='input:not([type="hidden"]),textarea,select,button,a[href],[role="button"],[role="tab"],[role="menuitem"],[contenteditable="true"]';
          var nodes=Array.from(document.querySelectorAll(sel));
          var items=[];
          var id=1;
          var hasPwd=false;
          var vw=window.innerWidth||390;
          var vh=window.innerHeight||844;
          for(var i=0;i<nodes.length && items.length<$MAX_ELEMENTS;i++){
            var el=nodes[i];
            if(el.disabled || el.getAttribute('aria-disabled')==='true') continue;
            var tag=(el.tagName||'').toLowerCase();
            var itype=(el.type||'').toLowerCase();
            if(itype==='password'){ hasPwd=true; continue; }
            var r=el.getBoundingClientRect();
            if(r.width<10 || r.height<10) continue;
            if(r.bottom<-120 || r.top>vh*2.2 || r.right<0 || r.left>vw+40) continue;
            var st=getComputedStyle(el);
            if(st.visibility==='hidden'||st.display==='none'||parseFloat(st.opacity||'1')===0) continue;
            var kind=(tag==='input'||tag==='textarea')?'input':(tag==='select'?'select':(tag==='a'?'link':(el.getAttribute('role')==='tab'?'tab':'button')));
            var rawLabel=(el.innerText||el.getAttribute('aria-label')||el.getAttribute('placeholder')||el.getAttribute('title')||el.value||el.name||'').replace(/\s+/g,' ').trim();
            if(!rawLabel && kind==='input') rawLabel='text field';
            if(!rawLabel) continue;
            var label=rawLabel.slice(0,68);
            var low=(label+' '+(el.name||'')+' '+(el.id||'')).toLowerCase();
            var sensitive=/\b(password|passcode|otp|cvv|card number|credit card|debit card|pay now|place order|buy now|checkout|delete account|remove account|transfer money|send money|unsubscribe|sign out)\b/i.test(low);
            var hrefHint='';
            if(tag==='a' && el.getAttribute('href')){
              try{
                var u=new URL(el.href,location.href);
                if(u.protocol==='http:'||u.protocol==='https:'){
                  hrefHint=(u.hostname.replace(/^www\./,'')+u.pathname).slice(0,40);
                }
              }catch(_e){}
            }
            el.setAttribute('data-ondwave-id',String(id));
            items.push({id:id,kind:kind,label:label,href:hrefHint,sensitive:sensitive});
            id++;
          }
          var v=document.querySelector('video,audio');
          var vState=v?(v.paused?'paused':'playing'):'none';
          var vSpeed=v?Math.round((v.playbackRate||1)*100)/100:1.0;
          var bodyTxt=((document.body&&document.body.innerText)||'').slice(0,3000).toLowerCase();
          var hasGate=/\b(captcha|verify you are human|one-time password|enter otp|2-step verification)\b/i.test(bodyTxt);
          var maxS=Math.max(1,(document.documentElement.scrollHeight||1)-vh);
          var sp=Math.min(100,Math.max(0,Math.round(((window.scrollY||0)/maxS)*100)));
          return JSON.stringify({
            url:location.href||'',
            title:(document.title||'').slice(0,80),
            host:(location.hostname||'').replace(/^www\./,'').replace(/^m\./,''),
            scrollPct:sp,
            videoState:vState,
            videoSpeed:vSpeed,
            hasPwd:hasPwd,
            hasGate:hasGate,
            elements:items
          });
        })();
    """.trimIndent()

    fun parseSnapshot(rawJsResult: String?): PageSnapshot {
        if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return PageSnapshot()
        return runCatching {
            val unwrapped = JSONTokener(rawJsResult).nextValue()?.toString().orEmpty()
            val obj = JSONObject(unwrapped)
            val arr = obj.optJSONArray("elements") ?: JSONArray()
            val els = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", -1)
                    if (id <= 0) continue
                    add(
                        DomElement(
                            id = id,
                            kind = o.optString("kind", "button"),
                            label = o.optString("label", "").trim(),
                            hrefHint = o.optString("href", "").trim(),
                            isSensitive = o.optBoolean("sensitive", false)
                        )
                    )
                }
            }
            PageSnapshot(
                url = obj.optString("url", ""),
                title = obj.optString("title", ""),
                host = obj.optString("host", "").lowercase(Locale.ROOT),
                scrollPercent = obj.optInt("scrollPct", 0).coerceIn(0, 100),
                videoState = obj.optString("videoState", "none"),
                videoSpeed = obj.optDouble("videoSpeed", 1.0).coerceIn(0.5, 3.0),
                hasPasswordField = obj.optBoolean("hasPwd", false),
                hasOtpOrCaptcha = obj.optBoolean("hasGate", false),
                elements = els
            )
        }.getOrDefault(PageSnapshot())
    }

    fun buildClickByIdJs(id: Int): String = """
        (function(){
          var el=document.querySelector('[data-ondwave-id="$id"]');
          if(!el) return JSON.stringify({status:'missing',url:location.href||''});
          var before=location.href||'';
          var label=(el.innerText||el.getAttribute('aria-label')||el.value||'element').replace(/\s+/g,' ').trim().slice(0,50);
          el.scrollIntoView({behavior:'smooth',block:'center'});
          el.click();
          return JSON.stringify({status:'ok',label:label,before:before,url:location.href||''});
        })();
    """.trimIndent()

    fun buildTypeByIdJs(id: Int, value: String, submit: Boolean): String {
        val lit = JSONObject.quote(value)
        return """
            (function(){
              var el=document.querySelector('[data-ondwave-id="$id"]');
              if(!el) return JSON.stringify({status:'missing'});
              var itype=(el.type||'').toLowerCase();
              if(itype==='password') return JSON.stringify({status:'sensitive',reason:'Password fields require manual entry'});
              el.focus();
              if(el.isContentEditable){ el.textContent=$lit; }
              else {
                var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;
                var setter=Object.getOwnPropertyDescriptor(proto,'value');
                if(setter&&setter.set) setter.set.call(el,$lit); else el.value=$lit;
              }
              el.dispatchEvent(new Event('input',{bubbles:true}));
              el.dispatchEvent(new Event('change',{bubbles:true}));
              if($submit){
                var form=el.closest('form');
                if(form){ if(form.requestSubmit) form.requestSubmit(); else form.submit(); }
                else {
                  el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));
                  el.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));
                }
              }
              return JSON.stringify({status:'ok',label:(el.getAttribute('aria-label')||el.placeholder||'input').slice(0,40)});
            })();
        """.trimIndent()
    }
}
