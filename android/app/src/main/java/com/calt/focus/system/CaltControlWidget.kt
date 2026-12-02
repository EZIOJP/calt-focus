package com.calt.focus.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.calt.focus.MainActivity
import com.calt.focus.R
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Home-screen PC remote: Start CALT, Lock, media keys, PC volume, and Power off (30 s delay, tap again to cancel).
 * Taps run through the PC hub over Tailscale without opening the app. Sleep is intentionally not here.
 * Each tap is tagged with a per-install token, so other apps cannot trigger PC commands.
 */
class CaltControlWidget : AppWidgetProvider() {
    private data class Btn(val viewId: Int, val action: String)

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> mgr.updateAppWidget(id, buildViews(ctx)) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION) {
            super.onReceive(ctx, intent)
            return
        }
        val action = intent.getStringExtra(EXTRA_ACTION) ?: return
        if (intent.getStringExtra(EXTRA_TOKEN).orEmpty() != tokenOf(ctx)) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val msg = runAction(ctx, action)
                prefs(ctx).edit().putString(KEY_STATUS, msg).apply()
            } catch (e: Exception) {
                prefs(ctx).edit().putString(KEY_STATUS, "Failed: ${e.message ?: "unknown error"}").apply()
            } finally {
                refreshAll(ctx)
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.calt.focus.PC_CONTROL"
        private const val EXTRA_ACTION = "pc_action"
        private const val EXTRA_TOKEN = "pc_token"
        private const val PREFS = "calt_control_widget"
        private const val KEY_STATUS = "status"
        private const val KEY_TOKEN = "token"
        private const val KEY_POWER_AT = "power_at"
        private const val APP_PREFS = "calt_focus_prefs"
        /** After a power-off request, a second tap within this window cancels the shutdown. */
        private const val POWER_CANCEL_WINDOW_MS = 45_000L

        /** "power" is a toggle handled in [runAction]: it requests a 30 s shutdown, or cancels a pending one. */
        private val BUTTONS = listOf(
            Btn(R.id.ctl_start, "start"),
            Btn(R.id.ctl_lock, "lock"),
            Btn(R.id.ctl_prev, "media_prev"),
            Btn(R.id.ctl_play, "media_play_pause"),
            Btn(R.id.ctl_next, "media_next"),
            Btn(R.id.ctl_vol_down, "vol_down"),
            Btn(R.id.ctl_power, "power"),
            Btn(R.id.ctl_vol_up, "vol_up"),
        )

        private fun powerPending(ctx: Context): Boolean {
            val at = prefs(ctx).getLong(KEY_POWER_AT, 0L)
            return at > 0L && System.currentTimeMillis() - at < POWER_CANCEL_WINDOW_MS
        }

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CaltControlWidget::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        private fun tokenOf(ctx: Context): String {
            val p = prefs(ctx)
            return p.getString(KEY_TOKEN, null) ?: UUID.randomUUID().toString().also {
                p.edit().putString(KEY_TOKEN, it).apply()
            }
        }

        /** Hub address and key saved by the app. Null until the app has been opened and the vault is off. */
        private fun hubConfig(ctx: Context): HubConfig? {
            val p = ctx.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
            val key = p.getString("hub_key", null)?.takeIf { it.isNotBlank() } ?: return null
            val url = p.getString("hub_url", null)?.takeIf { it.isNotBlank() } ?: HubConfig().baseUrl
            val local = p.getString("hub_local_url", null)?.takeIf { it.isNotBlank() } ?: HubConfig().localBaseUrl
            return HubConfig(baseUrl = url, localBaseUrl = local, ingestKey = key)
        }

        private suspend fun runAction(ctx: Context, action: String): String {
            val cfg = hubConfig(ctx) ?: return "Open CALT Focus once to link the PC hub"
            if (action == "power") {
                val cancel = powerPending(ctx)
                val wire = if (cancel) "power_off_cancel" else "power_off"
                val msg = CaltHubClient.sendPcControl(cfg, wire)
                    ?: return "PC hub unreachable. Check Tailscale."
                prefs(ctx).edit().putLong(KEY_POWER_AT, if (cancel) 0L else System.currentTimeMillis()).apply()
                return msg
            }
            val msg = if (action == "start") {
                CaltHubClient.startPcDesktop(cfg)
            } else {
                CaltHubClient.sendPcControl(cfg, action)
            }
            return msg ?: "PC hub unreachable. Check Tailscale."
        }

        private fun buildViews(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_calt_controls)
            v.setTextViewText(R.id.ctl_status, prefs(ctx).getString(KEY_STATUS, null) ?: "Tap a control")
            v.setTextViewText(R.id.ctl_power, if (powerPending(ctx)) "Cancel off" else "Power off")
            val token = tokenOf(ctx)
            BUTTONS.forEachIndexed { i, b ->
                val intent = Intent(ctx, CaltControlWidget::class.java)
                    .setAction(ACTION)
                    .putExtra(EXTRA_ACTION, b.action)
                    .putExtra(EXTRA_TOKEN, token)
                v.setOnClickPendingIntent(
                    b.viewId,
                    PendingIntent.getBroadcast(
                        ctx,
                        300 + i,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
            val open = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            v.setOnClickPendingIntent(
                R.id.ctl_title,
                PendingIntent.getActivity(ctx, 310, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            return v
        }
    }
}
