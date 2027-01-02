package com.adshield.app.engine

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.adshield.app.AdShieldApp
import com.adshield.app.R
import com.adshield.app.ui.MediaHubActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

/**
 * Periodic on-device background worker for Fokk Epoch live monitors.
 * Zero server cost: fetches watched pages directly on-device via Jsoup,
 * evaluates the pinned CSS selector, and posts a local notification on change.
 */
class FokkEpochMonitorWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val changedCount = checkAllMonitorsNow(applicationContext, notifyOnChange = true)
        return if (changedCount >= 0) Result.success() else Result.retry()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "fokk_epoch_monitor_work"
        const val PREF_EPOCH_NOTIFICATIONS_ENABLED = "epoch_notifications_enabled"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        fun schedule(context: Context) {
            val store = FokkEpochStore.getInstance(context)
            if (store.getMonitorCount() == 0) {
                WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val isPro = VpnEngine.isProModeEnabled(context)
            val intervalHours = if (isPro) 1L else 24L
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<FokkEpochMonitorWorker>(intervalHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        suspend fun checkAllMonitorsNow(context: Context, notifyOnChange: Boolean): Int = withContext(Dispatchers.IO) {
            val store = FokkEpochStore.getInstance(context)
            val monitors = store.listMonitors()
            if (monitors.isEmpty()) return@withContext 0

            var changedTotal = 0
            val byUrl = monitors.groupBy { it.url }
            for ((url, group) in byUrl) {
                val doc = runCatching {
                    Jsoup.connect(url)
                        .userAgent(USER_AGENT)
                        .timeout(12_000)
                        .followRedirects(true)
                        .get()
                }.getOrNull()
                if (doc == null) {
                    for (mon in group) {
                        store.recordMonitorCheckError(mon.id, "Page didn't load")
                    }
                    continue
                }

                for (mon in group) {
                    val primaryText = runCatching {
                        doc.selectFirst(mon.selector)?.text()?.trim().orEmpty()
                    }.getOrDefault("")
                    val newText = primaryText.ifBlank { extractFallbackPriceOrMeta(doc, mon) }
                    if (newText.isBlank()) {
                        store.recordMonitorCheckError(mon.id, "Page didn't load")
                        continue
                    }
                    if (store.updateMonitorValue(mon.id, newText)) {
                        changedTotal++
                        val isProFlow = VpnEngine.isProModeEnabled(context)
                        val matchingFlows = OndwaveFlowEngine.evaluateMatchingFlows(
                            flows = OndwaveFlowEngine.loadFlows(context),
                            trigger = OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
                            rawUrl = mon.url,
                            textContent = "${mon.title} $newText",
                            masterEnabled = OndwaveFlowEngine.isMasterEnabled(context),
                            isPro = isProFlow
                        )
                        var notifiedByFlow = false
                        for (flow in matchingFlows) {
                            val summary = flow.actions.joinToString(" · ") { it.shortChip }
                            OndwaveFlowEngine.recordRun(context, flow.id, mon.domain, "$summary ($newText)".take(140))
                            if (notifyOnChange && OndwaveFlowEngine.FlowActionType.NOTIFY_ALERT in flow.actions) {
                                postFlowNotification(context, flow, mon, newText)
                                notifiedByFlow = true
                            }
                        }
                        if (notifyOnChange && !notifiedByFlow) {
                            postChangeNotification(context, mon, newText)
                        }
                    }
                }
            }
            changedTotal
        }

        suspend fun checkSingleMonitorNow(context: Context, monitorId: Long): Boolean = withContext(Dispatchers.IO) {
            val store = FokkEpochStore.getInstance(context)
            val mon = store.listMonitors().firstOrNull { it.id == monitorId } ?: return@withContext false
            val doc = runCatching {
                Jsoup.connect(mon.url)
                    .userAgent(USER_AGENT)
                    .timeout(12_000)
                    .followRedirects(true)
                    .get()
            }.getOrNull()
            if (doc == null) {
                store.recordMonitorCheckError(mon.id, "Page didn't load")
                return@withContext false
            }
            val primaryText = runCatching {
                doc.selectFirst(mon.selector)?.text()?.trim().orEmpty()
            }.getOrDefault("")
            val newText = primaryText.ifBlank { extractFallbackPriceOrMeta(doc, mon) }
            if (newText.isBlank()) {
                store.recordMonitorCheckError(mon.id, "Page didn't load")
                return@withContext false
            }
            store.updateMonitorValue(mon.id, newText)
            true
        }

        private fun extractFallbackPriceOrMeta(doc: org.jsoup.nodes.Document, mon: EpochMonitor): String {
            val looksNumericOrPrice = Regex("""[\$€£₹¥]|\d""").containsMatchIn(mon.baselineValue)
            if (!looksNumericOrPrice) return ""
            // Structured commerce / SSR price metadata fallback when dynamic SPA class selectors shift
            val metaAmount = doc.selectFirst("meta[property='product:price:amount'], meta[property='og:price:amount'], meta[name='twitter:data1']")
                ?.attr("content")?.trim().orEmpty()
            val metaCurrency = doc.selectFirst("meta[property='product:price:currency'], meta[property='og:price:currency']")
                ?.attr("content")?.trim().orEmpty()
            if (metaAmount.isNotBlank() && metaAmount.any { it.isDigit() }) {
                return if (metaCurrency.isNotBlank() && !metaAmount.contains(metaCurrency, true)) "$metaCurrency $metaAmount" else metaAmount
            }
            val domPrice = doc.selectFirst(".a-price .a-offscreen, [data-testid*='price' i], [itemprop='price']")
                ?.let { el -> el.attr("content").ifBlank { el.text() } }
                ?.trim().orEmpty()
            if (domPrice.isNotBlank() && domPrice.length <= 48 && domPrice.any { it.isDigit() }) {
                return domPrice
            }
            // JSON-LD Product offers price fallback
            for (script in doc.select("script[type='application/ld+json']")) {
                val raw = script.data()
                val m = Regex(""""price"\s*:\s*"?([0-9]+(?:\.[0-9]{1,2})?)"?""").find(raw)
                if (m != null) {
                    val cur = Regex(""""priceCurrency"\s*:\s*"([A-Z]{3})"""").find(raw)?.groupValues?.getOrNull(1).orEmpty()
                    return if (cur.isNotBlank()) "$cur ${m.groupValues[1]}" else m.groupValues[1]
                }
            }
            return ""
        }

        private fun postChangeNotification(context: Context, mon: EpochMonitor, newValue: String) {
            val prefs = context.getSharedPreferences("adshield_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean(PREF_EPOCH_NOTIFICATIONS_ENABLED, true)) return
            runCatching {
                val intent = Intent(context, MediaHubActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("open_url", mon.url)
                }
                val pending = PendingIntent.getActivity(
                    context,
                    mon.id.toInt(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val notif = NotificationCompat.Builder(context, AdShieldApp.CHANNEL_ID_EPOCH)
                    .setSmallIcon(R.drawable.ic_notifications)
                    .setContentTitle("${mon.title} updated")
                    .setContentText("${mon.currentValue} -> ${newValue.take(120)}")
                    .setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText("${mon.domain}\n${mon.currentValue} -> ${newValue.take(200)}")
                    )
                    .setAutoCancel(true)
                    .setContentIntent(pending)
                    .build()
                nm.notify(42000 + mon.id.toInt(), notif)
            }
        }

        private fun postFlowNotification(
            context: Context,
            flow: OndwaveFlowEngine.FlowRule,
            mon: EpochMonitor,
            newValue: String
        ) {
            val prefs = context.getSharedPreferences("adshield_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean(PREF_EPOCH_NOTIFICATIONS_ENABLED, true)) return
            runCatching {
                val intent = Intent(context, MediaHubActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("open_url", mon.url)
                }
                val reqCode = 52000 + ((mon.id.toInt() * 31 + flow.id.hashCode()) and 0x0FFF)
                val pending = PendingIntent.getActivity(
                    context,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val summary = flow.actions.joinToString(" · ") { it.shortChip }
                val notif = NotificationCompat.Builder(context, AdShieldApp.CHANNEL_ID_EPOCH)
                    .setSmallIcon(R.drawable.ic_notifications)
                    .setContentTitle("${flow.name} · ${mon.title}")
                    .setContentText(newValue.take(120))
                    .setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText("${mon.domain} · $summary\n${mon.currentValue} -> ${newValue.take(200)}")
                    )
                    .setAutoCancel(true)
                    .setContentIntent(pending)
                    .build()
                nm.notify(reqCode, notif)
            }
        }
    }
}
