package com.adshield.app.engine

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Firefox-style Bring-Your-Own-AI Provider Panel engine for ondwave.
 *
 * - Zero API cost to Ondwave at any scale (users use their own free/paid AI accounts).
 * - Clean Reader-mode article extraction removes ads/menus/cookie clutter before handoff.
 * - Triple fallback for maximum reliability: URL ?q= prefill -> DOM auto-inject -> clipboard Paste chip.
 * - Real 128x128 official logos fetched from Google's favicon service and cached on disk,
 *   paired with instant offline vector fallback drawables.
 */
object OndwaveAiPanelEngine {

    private const val PREFS_NAME = "ondwave_ai_panel_prefs"
    private const val KEY_SELECTED_PROVIDER = "selected_ai_provider_id"
    private const val KEY_DEFAULT_MODE = "default_assistant_mode"
    private const val KEY_AUTO_FILL = "ai_panel_auto_fill"
    const val MAX_CONTEXT_CHARS = 3500

    enum class DefaultAssistantMode(val id: String) {
        FLOWS("flows"),
        AI("ai");

        companion object {
            fun fromId(id: String?): DefaultAssistantMode =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: FLOWS
        }
    }

    enum class AiProvider(
        val id: String,
        val displayName: String,
        val baseUrl: String,
        val logoDomain: String,
        val queryParamPrefix: String?,
        val accentHex: String,
        val darkSurfaceHex: String,
        val lightSurfaceHex: String
    ) {
        ORYN(
            id = "oryn",
            displayName = "Oryn AI",
            baseUrl = "",
            logoDomain = "",
            queryParamPrefix = null,
            accentHex = "#2DD4BF",
            darkSurfaceHex = "#08090C",
            lightSurfaceHex = "#F9F9F8"
        ),
        CHATGPT(
            id = "chatgpt",
            displayName = "ChatGPT",
            baseUrl = "https://chatgpt.com/",
            logoDomain = "chatgpt.com",
            queryParamPrefix = "https://chatgpt.com/?q=",
            accentHex = "#10A37F",
            darkSurfaceHex = "#000000",
            lightSurfaceHex = "#FFFFFF"
        ),
        CLAUDE(
            id = "claude",
            displayName = "Claude",
            baseUrl = "https://claude.ai/new",
            logoDomain = "claude.ai",
            queryParamPrefix = "https://claude.ai/new?q=",
            accentHex = "#D97757",
            darkSurfaceHex = "#1A1A18",
            lightSurfaceHex = "#FAF9F5"
        ),
        GEMINI(
            id = "gemini",
            displayName = "Gemini",
            baseUrl = "https://gemini.google.com/app",
            logoDomain = "gemini.google.com",
            queryParamPrefix = null,
            accentHex = "#4285F4",
            darkSurfaceHex = "#131314",
            lightSurfaceHex = "#FFFFFF"
        ),
        PERPLEXITY(
            id = "perplexity",
            displayName = "Perplexity",
            baseUrl = "https://www.perplexity.ai/",
            logoDomain = "perplexity.ai",
            queryParamPrefix = "https://www.perplexity.ai/search?q=",
            accentHex = "#20808D",
            darkSurfaceHex = "#191A1A",
            lightSurfaceHex = "#FCFCF9"
        ),
        DEEPSEEK(
            id = "deepseek",
            displayName = "DeepSeek",
            baseUrl = "https://chat.deepseek.com/",
            logoDomain = "deepseek.com",
            queryParamPrefix = null,
            accentHex = "#4D6BFE",
            darkSurfaceHex = "#0F1117",
            lightSurfaceHex = "#FFFFFF"
        ),
        COPILOT(
            id = "copilot",
            displayName = "Copilot",
            baseUrl = "https://copilot.microsoft.com/",
            logoDomain = "copilot.microsoft.com",
            queryParamPrefix = "https://copilot.microsoft.com/?q=",
            accentHex = "#0078D4",
            darkSurfaceHex = "#141414",
            lightSurfaceHex = "#FFFFFF"
        ),
        MISTRAL(
            id = "mistral",
            displayName = "Mistral",
            baseUrl = "https://chat.mistral.ai/chat",
            logoDomain = "mistral.ai",
            queryParamPrefix = null,
            accentHex = "#FA520F",
            darkSurfaceHex = "#141414",
            lightSurfaceHex = "#FFFFFF"
        );

        fun officialLogoUrl(): String =
            if (logoDomain.isBlank()) "" else "https://www.google.com/s2/favicons?sz=128&domain=$logoDomain"

        companion object {
            fun fromId(id: String?): AiProvider =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CHATGPT
        }
    }

    enum class PromptTemplate(val chipLabel: String, val instruction: String) {
        SUMMARIZE("Summarize", "Summarize this page clearly in 5 concise bullet points."),
        KEY_POINTS("Key points", "List the most important facts, numbers, and takeaways from this page."),
        EXPLAIN("Explain simply", "Explain this page in simple, plain language anyone can understand."),
        FACT_CHECK("Fact-check", "Critically fact-check the main claims on this page and point out anything uncertain or missing.")
    }

    fun loadSelectedProvider(context: Context): AiProvider =
        AiProvider.fromId(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SELECTED_PROVIDER, AiProvider.CHATGPT.id)
        )

    fun saveSelectedProvider(context: Context, provider: AiProvider) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_PROVIDER, provider.id)
            .apply()
    }

    fun loadDefaultMode(context: Context): DefaultAssistantMode =
        DefaultAssistantMode.fromId(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_DEFAULT_MODE, DefaultAssistantMode.FLOWS.id)
        )

    fun saveDefaultMode(context: Context, mode: DefaultAssistantMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DEFAULT_MODE, mode.id)
            .apply()
    }

    fun isAutoFillEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_FILL, true)

    fun setAutoFillEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_FILL, enabled)
            .apply()
    }

    /**
     * Builds the best launch URL for the chosen provider. Uses URL ?q= prefill only for
     * providers that officially support it and when the prompt fits cleanly under URL limits.
     */
    fun buildLaunchUrl(provider: AiProvider, prompt: String): String {
        val clean = prompt.trim()
        if (clean.isBlank()) return provider.baseUrl
        val prefix = provider.queryParamPrefix ?: return provider.baseUrl
        // Keep URLs safely under common proxy/browser limits (~1800 chars encoded); longer prompts use DOM inject + clipboard.
        val enc = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrDefault("")
        return if (enc.isNotBlank() && prefix.length + enc.length <= 1850) {
            prefix + enc
        } else {
            provider.baseUrl
        }
    }

    /**
     * Strips "; wv" from Android WebView user-agent so Google/Apple OAuth login works reliably
     * inside the docked AI panel (fixes the #1 WebView login blocker).
     */
    fun sanitizeUserAgentForOAuth(rawUa: String): String {
        return rawUa
            .replace("; wv", "")
            .replace(Regex("""\s+Version/\d+(?:\.\d+)*"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Extracts clean Reader-mode article text (headline, author, published date, clean paragraphs)
     * while stripping menus, ads, cookie banners, scripts, and footers.
     */
    fun buildCleanContextJs(): String = """
        (function(){
          function cleanText(s){ return (s||'').replace(/\s+/g,' ').trim(); }
          var title=cleanText(document.title||'');
          var h1=document.querySelector('h1');
          var heading=h1?cleanText(h1.innerText):title;
          var authorMeta=document.querySelector('meta[name="author"],meta[property="article:author"]');
          var author=authorMeta?cleanText(authorMeta.content):'';
          var pubMeta=document.querySelector('meta[property="article:published_time"],meta[name="publish-date"],time[datetime]');
          var published=pubMeta?cleanText(pubMeta.content||pubMeta.getAttribute('datetime')||pubMeta.innerText):'';
          var root=document.querySelector('article, [role="main"], main') || document.body;
          var bodyText='';
          if(root){
            var clone=root.cloneNode(true);
            clone.querySelectorAll('script,style,noscript,svg,nav,header,footer,aside,iframe,form,[role="navigation"],[aria-hidden="true"],[class*="cookie" i],[class*="banner" i],[class*="advert" i],[class*="newsletter" i]').forEach(function(n){n.remove();});
            var paras=Array.from(clone.querySelectorAll('p,li,h2,h3,blockquote'))
              .map(function(el){return cleanText(el.innerText);})
              .filter(function(t){return t.length>=28;});
            bodyText=paras.length>=3 ? paras.join('\n\n') : cleanText(clone.innerText);
          }
          var sel=(window.getSelection?cleanText(window.getSelection().toString()):'');
          return JSON.stringify({
            url:location.href||'',
            title:heading||title,
            author:author.slice(0,80),
            published:published.slice(0,40),
            selected:sel.slice(0,1200),
            body:bodyText.slice(0,$MAX_CONTEXT_CHARS)
          });
        })();
    """.trimIndent()

    fun buildPromptWithContext(
        instruction: String,
        pageTitle: String,
        pageUrl: String,
        cleanBody: String,
        author: String = "",
        published: String = "",
        selectedText: String = ""
    ): String = buildString {
        val inst = instruction.trim().ifBlank { PromptTemplate.SUMMARIZE.instruction }
        append(inst)
        val hasCtx = pageUrl.startsWith("http") || cleanBody.isNotBlank() || selectedText.isNotBlank()
        if (!hasCtx) return@buildString
        append("\n\n---\n")
        if (pageTitle.isNotBlank()) append("Title: ").append(pageTitle.trim().take(120)).append('\n')
        if (pageUrl.startsWith("http")) append("Source: ").append(pageUrl.trim()).append('\n')
        val meta = listOf(author.trim(), published.trim()).filter { it.isNotBlank() }.joinToString(" · ")
        if (meta.isNotBlank()) append("By/Date: ").append(meta).append('\n')
        if (selectedText.isNotBlank()) {
            append("\nHighlighted excerpt:\n").append(selectedText.trim().take(1200))
        } else if (cleanBody.isNotBlank()) {
            append("\nPage content:\n").append(cleanBody.trim().take(MAX_CONTEXT_CHARS))
        }
    }.trim()

    /**
     * React/ProseMirror-safe auto-fill script that drops the prompt into the provider's chat box
     * without blindly hitting submit (user reviews & taps Send — zero accidental sends).
     */
    fun buildAutoFillPromptJs(provider: AiProvider, prompt: String): String {
        val lit = JSONObject.quote(prompt)
        val selector = when (provider) {
            AiProvider.CHATGPT -> "#prompt-textarea, textarea[data-id], div[contenteditable='true']"
            AiProvider.CLAUDE -> "div.ProseMirror[contenteditable='true'], div[contenteditable='true']"
            AiProvider.GEMINI -> "rich-textarea div[contenteditable='true'], div[contenteditable='true']"
            AiProvider.PERPLEXITY -> "textarea[placeholder*='Ask' i], textarea, div[contenteditable='true']"
            AiProvider.DEEPSEEK -> "textarea#chat-input, textarea"
            AiProvider.COPILOT -> "textarea#userInput, textarea, div[contenteditable='true']"
            AiProvider.MISTRAL -> "textarea, div[contenteditable='true']"
            AiProvider.ORYN -> "textarea"
        }
        return """
            (function(){
              var txt=$lit;
              var el=document.querySelector(${JSONObject.quote(selector)});
              if(!el) return '0';
              el.focus();
              if(el.tagName==='TEXTAREA'||el.tagName==='INPUT'){
                var existing=(el.value||'').trim();
                if(existing.length>0) return 'has_text';
                var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;
                var setter=Object.getOwnPropertyDescriptor(proto,'value');
                if(setter&&setter.set) setter.set.call(el,txt); else el.value=txt;
                el.dispatchEvent(new Event('input',{bubbles:true}));
                el.dispatchEvent(new Event('change',{bubbles:true}));
                return '1';
              }
              if(el.isContentEditable){
                var cur=(el.innerText||'').trim();
                if(cur.length>0) return 'has_text';
                try{ document.execCommand('insertText',false,txt); }catch(_e){}
                if(!(el.innerText||'').trim()){ el.textContent=txt; }
                el.dispatchEvent(new Event('input',{bubbles:true}));
                return '1';
              }
              return '0';
            })();
        """.trimIndent()
    }

    /**
     * Detects explicit provider routing inside voice/typed requests:
     * "ask Claude to explain this" -> (CLAUDE, "explain this")
     * "ask ChatGPT who won the match" -> (CHATGPT, "who won the match")
     */
    fun detectProviderFromAsk(rawInput: String): Pair<AiProvider, String>? {
        val cleaned = OndwaveWakeWordEngine.stripAnyWakePrefix(rawInput.trim())
        val m = Regex(
            """^(?:ask|open)\s+(chatgpt|chat\s+gpt|claude|gemini|perplexity|deepseek|deep\s+seek|copilot|mistral|le\s+chat|oryn(?:\s+ai)?)\s*(?:to\s+)?(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(cleaned) ?: return null
        val provToken = m.groupValues[1].lowercase(Locale.ROOT).replace(" ", "")
        val prov = when (provToken) {
            "chatgpt" -> AiProvider.CHATGPT
            "claude" -> AiProvider.CLAUDE
            "gemini" -> AiProvider.GEMINI
            "perplexity" -> AiProvider.PERPLEXITY
            "deepseek" -> AiProvider.DEEPSEEK
            "copilot" -> AiProvider.COPILOT
            "mistral", "lechat" -> AiProvider.MISTRAL
            "oryn", "orynai" -> AiProvider.ORYN
            else -> return null
        }
        return prov to m.groupValues[2].trim()
    }
}
