package com.caxarnm.claudewidgets.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.caxarnm.claudewidgets.R
import com.caxarnm.claudewidgets.data.Scheduler

enum class Kind(val cls: Class<out BaseWidget>, val title: Int, val desc: Int) {
    AUTO(SteamAutoWidget::class.java, R.string.w_auto, R.string.w_auto_desc),
    SALE(SaleWidget::class.java, R.string.w_sale, R.string.w_sale_desc),
    DEALS(DealsWidget::class.java, R.string.w_deals, R.string.w_deals_desc),
    DASHBOARD(DashboardWidget::class.java, R.string.w_dashboard, R.string.w_dashboard_desc),
    PROFILE(ProfileWidget::class.java, R.string.w_profile, R.string.w_profile_desc),
    INVENTORY(InventoryWidget::class.java, R.string.w_inventory, R.string.w_inventory_desc),
    MESSAGES(MessagesWidget::class.java, R.string.w_messages, R.string.w_messages_desc),
    WISHLIST(WishlistWidget::class.java, R.string.w_wishlist, R.string.w_wishlist_desc),
}

abstract class BaseWidget(private val kind: Kind) : AppWidgetProvider() {

    private fun renderAsync(ctx: Context, ids: IntArray) {
        val pending = goAsync()
        Thread {
            try {
                // Быстрая отрисовка из кэша, затем фоновое обновление при необходимости.
                WidgetRenderer.render(ctx, kind, ids, allowNet = false)
                Scheduler.maybeInitialFetch(ctx)
            } catch (e: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = renderAsync(ctx, ids)

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) {
        renderAsync(ctx, intArrayOf(id))
        Scheduler.renderNow(ctx) // догрузить картинки под новый размер
    }

    override fun onEnabled(ctx: Context) {
        Scheduler.schedulePeriodic(ctx)
    }
}

class SteamAutoWidget : BaseWidget(Kind.AUTO)
class ProfileWidget : BaseWidget(Kind.PROFILE)
class SaleWidget : BaseWidget(Kind.SALE)
class DealsWidget : BaseWidget(Kind.DEALS)
class DashboardWidget : BaseWidget(Kind.DASHBOARD)
class InventoryWidget : BaseWidget(Kind.INVENTORY)
class MessagesWidget : BaseWidget(Kind.MESSAGES)
class WishlistWidget : BaseWidget(Kind.WISHLIST)

/** Кнопка ⟳ на виджете. */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Scheduler.refreshNow(ctx)
    }
}
