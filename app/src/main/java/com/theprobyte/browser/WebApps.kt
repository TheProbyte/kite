package com.theprobyte.browser

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri

/**
 * A site as an app on the home screen (hold the address: Add to home screen). Its icon is the site's mark as Kite
 * draws it (its touch icon when it has one); tapped, Kite opens straight to that site (its tab if one's open, else a
 * new one), the dock melted into the line at once, desktop as the site has it. Nothing leaves the phone: the
 * launcher keeps the address and the picture.
 */
object WebApps {
    const val EXTRA = "com.theprobyte.browser.APP"
    private const val SIZE = 192

    fun can(ctx: Context) = ctx.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    /** Asks the launcher to pin [t]'s site; false if it can't. The launcher shows its own confirm. */
    fun add(ctx: Context, t: Tab): Boolean {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported || t.blank || t.isPrivate) return false
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        MarkArt(SIZE / 48f).draw(Canvas(bmp), RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), SIZE * 0.24f, t.icon, t.url, t.title)
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(t.url), ctx, MainActivity::class.java)
            .putExtra(EXTRA, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val short = Address.shortName(t.title, t.url).ifEmpty { Address.host(t.url) }
        val info = ShortcutInfo.Builder(ctx, "site:" + Address.host(t.url))
            .setShortLabel(t.label ?: short)
            .setLongLabel(t.name)
            .setIcon(Icon.createWithBitmap(bmp))
            .setIntent(open)
            .build()
        return try { sm.requestPinShortcut(info, null) } catch (_: Exception) { false }
    }
}
