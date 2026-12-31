package com.adshield.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Lightweight local-only store (zero cloud sync, zero DB migration risk) backing:
 * 1. Reusable **Oryn Cards** — customizable 1-tap prompt presets runnable on any page or Home.
 * 2. Scoped **Missions** — named tab/note bundles keeping research isolated instead of across 30 messy tabs.
 */
object OrynWorkspaceStore {

    private const val PREFS_NAME = "adshield_prefs"
    private const val KEY_CARDS = "oryn_reusable_cards_v1"
    private const val KEY_MISSIONS = "oryn_missions_v1"
    private const val MAX_CARDS = 20
    private const val MAX_MISSIONS = 25
    private const val MAX_ITEMS_PER_MISSION = 30

    data class OrynCard(
        val id: String,
        val title: String,
        val prompt: String,
        val isBuiltIn: Boolean = false
    )

    data class MissionItem(
        val url: String,
        val title: String,
        val note: String = "",
        val savedAtMs: Long = System.currentTimeMillis()
    )

    data class MissionGroup(
        val id: String,
        val name: String,
        val items: List<MissionItem>,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    val DEFAULT_CARDS: List<OrynCard> = listOf(
        OrynCard(
            id = "builtin_morning_brief",
            title = "Morning Brief",
            prompt = "Give me today's top verified global and local headlines as crisp numbered takeaways with sources.",
            isBuiltIn = true
        ),
        OrynCard(
            id = "builtin_claim_audit",
            title = "Claim & Bias Audit",
            prompt = "Audit the main claims on this page: separate verified facts from opinion, flag missing context, and check corroboration.",
            isBuiltIn = true
        ),
        OrynCard(
            id = "builtin_specs_price",
            title = "Specs & Price Check",
            prompt = "Extract the key specs, pricing, trade-offs, and better alternatives mentioned or relevant to this page.",
            isBuiltIn = true
        ),
        OrynCard(
            id = "builtin_action_items",
            title = "Extract Action Items",
            prompt = "Pull out concrete action items, deadlines, dates, numbers, and key decisions from this page.",
            isBuiltIn = true
        )
    )

    fun listCards(context: Context): List<OrynCard> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CARDS, null)
        if (raw.isNullOrBlank()) return DEFAULT_CARDS
        val custom = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val title = o.optString("title").trim()
                    val prompt = o.optString("prompt").trim()
                    if (id.isNotEmpty() && title.isNotEmpty() && prompt.isNotEmpty()) {
                        add(OrynCard(id = id, title = title, prompt = prompt, isBuiltIn = o.optBoolean("builtIn", false)))
                    }
                }
            }
        }.getOrDefault(emptyList())
        return if (custom.isEmpty()) DEFAULT_CARDS else custom
    }

    private fun saveCards(context: Context, cards: List<OrynCard>) {
        val arr = JSONArray()
        cards.take(MAX_CARDS).forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("title", c.title)
                put("prompt", c.prompt)
                put("builtIn", c.isBuiltIn)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CARDS, arr.toString())
            .apply()
    }

    fun addCustomCard(context: Context, title: String, prompt: String): OrynCard? {
        val cleanTitle = title.trim().take(32)
        val cleanPrompt = prompt.trim().take(320)
        if (cleanTitle.isEmpty() || cleanPrompt.length < 4) return null
        val existing = listCards(context).toMutableList()
        val card = OrynCard(id = UUID.randomUUID().toString(), title = cleanTitle, prompt = cleanPrompt, isBuiltIn = false)
        existing.add(0, card)
        saveCards(context, existing.take(MAX_CARDS))
        return card
    }

    fun deleteCard(context: Context, id: String) {
        val remaining = listCards(context).filterNot { it.id == id }
        saveCards(context, remaining.ifEmpty { DEFAULT_CARDS })
    }

    fun listMissions(context: Context): List<MissionGroup> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MISSIONS, null)
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    val itemsArr = o.optJSONArray("items") ?: JSONArray()
                    val items = buildList {
                        for (j in 0 until itemsArr.length()) {
                            val itObj = itemsArr.optJSONObject(j) ?: continue
                            val url = itObj.optString("url").trim()
                            val title = itObj.optString("title").trim()
                            if (url.isNotEmpty() || title.isNotEmpty()) {
                                add(
                                    MissionItem(
                                        url = url,
                                        title = title.ifBlank { url },
                                        note = itObj.optString("note").trim(),
                                        savedAtMs = itObj.optLong("savedAtMs", 0L)
                                    )
                                )
                            }
                        }
                    }
                    add(MissionGroup(id = id, name = name, items = items, updatedAtMs = o.optLong("updatedAtMs", 0L)))
                }
            }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    private fun saveMissions(context: Context, missions: List<MissionGroup>) {
        val arr = JSONArray()
        missions.take(MAX_MISSIONS).forEach { m ->
            val itemsArr = JSONArray()
            m.items.take(MAX_ITEMS_PER_MISSION).forEach { item ->
                itemsArr.put(JSONObject().apply {
                    put("url", item.url)
                    put("title", item.title)
                    put("note", item.note)
                    put("savedAtMs", item.savedAtMs)
                })
            }
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.name)
                put("updatedAtMs", m.updatedAtMs)
                put("items", itemsArr)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MISSIONS, arr.toString())
            .apply()
    }

    fun savePageToMission(
        context: Context,
        missionName: String,
        url: String,
        title: String,
        note: String = ""
    ): MissionGroup? {
        val cleanName = missionName.trim().take(40)
        val cleanUrl = url.trim()
        val cleanTitle = title.trim().take(120).ifBlank { cleanUrl.take(80) }
        if (cleanName.isEmpty() || (cleanUrl.isEmpty() && cleanTitle.isEmpty())) return null

        val all = listMissions(context).toMutableList()
        val idx = all.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        val newItem = MissionItem(url = cleanUrl, title = cleanTitle, note = note.trim().take(260), savedAtMs = System.currentTimeMillis())
        val updated = if (idx >= 0) {
            val existing = all.removeAt(idx)
            val dedup = existing.items.filterNot { cleanUrl.isNotEmpty() && it.url.equals(cleanUrl, ignoreCase = true) }
            existing.copy(items = (listOf(newItem) + dedup).take(MAX_ITEMS_PER_MISSION), updatedAtMs = System.currentTimeMillis())
        } else {
            MissionGroup(id = UUID.randomUUID().toString(), name = cleanName, items = listOf(newItem), updatedAtMs = System.currentTimeMillis())
        }
        all.add(0, updated)
        saveMissions(context, all.take(MAX_MISSIONS))
        return updated
    }

    fun deleteMission(context: Context, id: String) {
        saveMissions(context, listMissions(context).filterNot { it.id == id })
    }

    fun removeItemFromMission(context: Context, missionId: String, url: String, title: String) {
        val updated = listMissions(context).map { m ->
            if (m.id != missionId) m
            else m.copy(
                items = m.items.filterNot {
                    (url.isNotEmpty() && it.url.equals(url, ignoreCase = true)) ||
                        (url.isEmpty() && it.title.equals(title, ignoreCase = true))
                },
                updatedAtMs = System.currentTimeMillis()
            )
        }
        saveMissions(context, updated)
    }
}
