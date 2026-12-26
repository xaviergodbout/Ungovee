package app.ungovee.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import app.ungovee.MainActivity
import app.ungovee.R
import app.ungovee.control.ToggleService
import app.ungovee.data.Light
import app.ungovee.ungovee

/** One light, one switch. */
class SingleLightWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { Widgets.updateSingle(context, manager, it) }

    override fun onDeleted(context: Context, ids: IntArray) =
        ids.forEach { context.ungovee.store.setWidgetLight(it, null) }
}

/** Every light, with a switch each and one for all of them. */
class AllLightsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { Widgets.updateAllLights(context, manager, it) }
}

/** Remembers the light for a widget that was added from inside the app. */
class WidgetPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val lightId = intent.getStringExtra(ToggleService.EXTRA_LIGHT) ?: return
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        context.ungovee.store.setWidgetLight(widgetId, lightId)
        Widgets.updateSingle(context, AppWidgetManager.getInstance(context), widgetId)
    }
}

object Widgets {
    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        manager.getAppWidgetIds(ComponentName(context, SingleLightWidget::class.java))
            .forEach { updateSingle(context, manager, it) }
        manager.getAppWidgetIds(ComponentName(context, AllLightsWidget::class.java))
            .forEach { updateAllLights(context, manager, it) }
    }

    /** Asks the launcher to place a widget. False when the launcher does not support that. */
    fun pinSingle(context: Context, lightId: String): Boolean {
        val callback = PendingIntent.getBroadcast(
            context, lightId.hashCode(),
            Intent(context, WidgetPinnedReceiver::class.java).putExtra(ToggleService.EXTRA_LIGHT, lightId),
            // The launcher adds the new widget's id to this intent.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return pin(context, SingleLightWidget::class.java, callback)
    }

    fun pinAllLights(context: Context) = pin(context, AllLightsWidget::class.java, null)

    private fun pin(context: Context, provider: Class<*>, callback: PendingIntent?): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(ComponentName(context, provider), null, callback)
    }

    fun updateSingle(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val light = context.ungovee.store.run { widgetLight(widgetId)?.let(::get) }
        // The launcher picks the layout that fits the widget's current size.
        val views = RemoteViews(
            mapOf(
                SizeF(40f, 40f) to single(context, R.layout.widget_single_small, light, widgetId),
                SizeF(130f, 40f) to single(context, R.layout.widget_single_wide, light, widgetId),
                SizeF(110f, 110f) to single(context, R.layout.widget_single_tall, light, widgetId),
            )
        )
        manager.updateAppWidget(widgetId, views)
    }

    private fun single(context: Context, layout: Int, light: Light?, widgetId: Int) =
        RemoteViews(context.packageName, layout).apply {
            val on = light?.state?.isOn == true
            setTextViewText(R.id.name, light?.name ?: context.getString(R.string.no_light))
            setTextViewText(R.id.status, light?.let { status(context, it) } ?: context.getString(R.string.tap_to_choose))
            setInt(R.id.root, "setBackgroundResource", if (on) R.drawable.widget_bg_on else R.drawable.widget_bg_off)
            setColor(R.id.name, "setTextColor", if (on) R.color.widget_on_text else R.color.widget_text)
            setColor(R.id.status, "setTextColor", if (on) R.color.widget_on_text else R.color.widget_text_muted)
            icon(on)
            setContentDescription(R.id.root, light?.let { "${it.name}, ${status(context, it)}" } ?: context.getString(R.string.choose_light))
            setOnClickPendingIntent(
                R.id.root,
                if (light == null) chooseLight(context, widgetId) else toggleOne(context, light),
            )
        }

    fun updateAllLights(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val lights = context.ungovee.store.lights.value
        val onCount = lights.count { it.state.isOn }
        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        lights.forEach { light ->
            val row = RemoteViews(context.packageName, R.layout.widget_list_row).apply {
                val on = light.state.isOn
                setTextViewText(R.id.name, light.name)
                setTextViewText(R.id.status, status(context, light))
                icon(on)
                setImageViewResource(R.id.toggle, if (on) R.drawable.switch_on else R.drawable.switch_off)
                setContentDescription(R.id.row, "${light.name}, ${status(context, light)}")
                setOnClickFillInIntent(R.id.row, Intent().putExtra(ToggleService.EXTRA_LIGHT, light.id))
            }
            items.addItem(light.id.hashCode().toLong(), row)
        }
        val views = RemoteViews(context.packageName, R.layout.widget_list).apply {
            setTextViewText(
                R.id.summary,
                when (onCount) {
                    0 -> context.getString(R.string.all_off)
                    lights.size -> context.getString(R.string.all_on)
                    else -> context.getString(R.string.some_on, onCount, lights.size)
                },
            )
            setImageViewResource(R.id.all, if (onCount > 0) R.drawable.switch_on else R.drawable.switch_off)
            setViewVisibility(R.id.all, if (lights.isEmpty()) View.GONE else View.VISIBLE)
            setOnClickPendingIntent(R.id.all, toggleAll(context))
            setOnClickPendingIntent(R.id.header, openApp(context))
            setRemoteAdapter(R.id.list, items.build())
            setEmptyView(R.id.list, R.id.empty)
            setOnClickPendingIntent(R.id.empty, openApp(context))
            setPendingIntentTemplate(R.id.list, rowTemplate(context))
        }
        manager.updateAppWidget(widgetId, views)
    }

    private fun RemoteViews.icon(on: Boolean) {
        setInt(R.id.icon, "setBackgroundResource", if (on) R.drawable.icon_bg_on else R.drawable.icon_bg_off)
        setImageViewResource(R.id.icon, if (on) R.drawable.ic_bulb_on else R.drawable.ic_bulb_off)
    }

    private fun status(context: Context, light: Light) =
        if (light.state.isOn) context.getString(R.string.on_percent, light.state.brightness)
        else context.getString(R.string.off)

    /** Without the Bluetooth permission a toggle cannot work, so open the app, which asks for it. */
    private fun serviceOrApp(context: Context, intent: Intent, code: Int, flags: Int) =
        if (context.ungovee.controller.hasPermission()) {
            PendingIntent.getForegroundService(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or flags)
        } else {
            openApp(context)
        }

    private fun toggleOne(context: Context, light: Light) = serviceOrApp(
        context,
        // The address in the data keeps the intents of different lights apart.
        ToggleService.toggle(context, light.id).setData(Uri.fromParts("light", light.id, null)),
        0, PendingIntent.FLAG_IMMUTABLE,
    )

    private fun toggleAll(context: Context) = serviceOrApp(
        context, Intent(context, ToggleService::class.java).setAction(ToggleService.ACTION_TOGGLE_ALL),
        1, PendingIntent.FLAG_IMMUTABLE,
    )

    private fun rowTemplate(context: Context) = serviceOrApp(
        context, Intent(context, ToggleService::class.java).setAction(ToggleService.ACTION_TOGGLE),
        // Each row fills in its own light.
        2, PendingIntent.FLAG_MUTABLE,
    )

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun chooseLight(context: Context, widgetId: Int) = PendingIntent.getActivity(
        context, widgetId,
        Intent(context, WidgetSetupActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .setData(Uri.fromParts("widget", widgetId.toString(), null)),
        PendingIntent.FLAG_IMMUTABLE,
    )
}
