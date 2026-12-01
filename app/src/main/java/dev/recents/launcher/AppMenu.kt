package dev.recents.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

private fun RecentsService.lockedSet(): Set<String> {
    val raw = getSharedPreferences("locked", Context.MODE_PRIVATE).getString("list", "") ?: ""
    return raw.split("\n").filter { it.isNotEmpty() }.toSet()
}

internal fun RecentsService.isLocked(pkg: String): Boolean = pkg in lockedSet()

internal fun RecentsService.toggleLock(pkg: String): Boolean {
    val set = lockedSet().toMutableSet()
    val nowLocked = if (pkg in set) {
        set.remove(pkg)
        false
    } else {
        set.add(pkg)
        true
    }
    getSharedPreferences("locked", Context.MODE_PRIVATE)
        .edit()
        .putString("list", set.joinToString("\n"))
        .apply()
    return nowLocked
}

internal fun RecentsService.closeAllUnlocked() {
    val locked = lockedSet()
    val all = readList()
    if (all.none { it in locked }) {
        saveList(emptyList())
        closeAllReal()
    } else {
        saveList(all.filter { it in locked })
        for (p in all) {
            if (p !in locked) closeRealTask(p)
        }
    }
}

internal fun RecentsService.openAppInfo(pkg: String) {
    val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
    openApp(pkg, i, "com.android.settings")
}

internal fun RecentsService.startSplit(pkg: String) {
    openApp(pkg)
    Handler(Looper.getMainLooper()).postDelayed({
        performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
    }, 900)
}

internal fun RecentsService.showAppMenu(layer: FrameLayout, page: View, pkg: String) {
    val parts = page.tag as? CardParts ?: return
    val anchor = parts.header
    layer.removeAllViews()

    fun close() {
        layer.visibility = View.GONE
        layer.removeAllViews()
    }

    val menu = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.parseColor("#F22A2D33"))
        }
        setPadding(0, dp(6), 0, dp(6))
        isClickable = true
    }

    fun item(label: String, onClick: () -> Unit) {
        menu.addView(
            TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(dp(20), 0, dp(20), 0)
                gravity = android.view.Gravity.CENTER_VERTICAL
                setOnClickListener {
                    close()
                    onClick()
                }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48))
        )
    }

    item("Informa\u00e7\u00f5es do app") { openAppInfo(pkg) }
    item("Tela dividida") { startSplit(pkg) }
    item(if (isLocked(pkg)) "Desbloquear" else "Bloquear") {
        val now = toggleLock(pkg)
        parts.lock.visibility = if (now) View.VISIBLE else View.GONE
    }

    val loc = IntArray(2)
    anchor.getLocationInWindow(loc)
    val menuW = dp(230)
    val screenW = resources.displayMetrics.widthPixels
    val cx = loc[0] + anchor.width * page.scaleX / 2f
    val left = (cx - menuW / 2f).toInt().coerceIn(dp(12), maxOf(dp(12), screenW - menuW - dp(12)))
    val top = loc[1] + (anchor.height * page.scaleY).toInt() + dp(8)

    layer.addView(
        menu,
        FrameLayout.LayoutParams(menuW, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = left
            topMargin = top
        }
    )
    layer.visibility = View.VISIBLE
}
