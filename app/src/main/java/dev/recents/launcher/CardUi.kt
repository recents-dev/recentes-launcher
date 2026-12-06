package dev.recents.launcher

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

internal class CardParts(
    val pkg: String,
    val scrim: View,
    val header: View,
    val lock: View,
    val thumb: ImageView,
    val placeholder: View
)

internal fun RecentsService.buildCard(
    pkg: String,
    cardW: Int,
    cardH: Int,
    iconSize: Int,
    headerH: Int,
    slot: Int,
    onMenu: (String, View) -> Unit,
    onRemoved: (View) -> Unit
): View {
    val page = FrameLayout(this).apply {
        clipChildren = false
        layoutParams = LinearLayout.LayoutParams(cardW, cardH + headerH).apply {
            setMargins(slot, 0, slot, 0)
        }
    }

    val body = FrameLayout(this).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#FF30343C"), Color.parseColor("#FF1D2026"))
        ).apply { cornerRadius = dp(28).toFloat() }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }
    val cached = Thumbs.cache[pkg]
    val placeholder = ImageView(this).apply {
        setImageDrawable(iconOf(pkg))
        visibility = if (cached != null) View.GONE else View.VISIBLE
    }
    body.addView(placeholder, FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER))
    val thumb = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        if (cached != null) setImageBitmap(cached)
        visibility = if (cached != null) View.VISIBLE else View.GONE
    }
    body.addView(
        thumb,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    )
    val lock = TextView(this).apply {
        text = "\uD83D\uDD12"
        textSize = 20f
        visibility = if (isLocked(pkg)) View.VISIBLE else View.GONE
    }
    body.addView(
        lock,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = dp(12)
            rightMargin = dp(14)
        }
    )
    val scrim = View(this).apply {
        setBackgroundColor(Color.BLACK)
        alpha = 0f
    }
    body.addView(
        scrim,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    )
    page.addView(body, FrameLayout.LayoutParams(cardW, cardH).apply { topMargin = headerH })

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    header.addView(
        ImageView(this).apply {
            setImageDrawable(iconOf(pkg))
            setOnClickListener {
                if (header.alpha > 0.5f) onMenu(pkg, page)
            }
        },
        LinearLayout.LayoutParams(iconSize, iconSize)
    )
    page.addView(
        header,
        FrameLayout.LayoutParams(
            cardW,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
    )

    page.tag = CardParts(pkg, scrim, header, lock, thumb, placeholder)
    attachGestures(page, pkg, onRemoved)
    return page
}

internal fun RecentsService.attachGestures(card: View, pkg: String, onRemoved: (View) -> Unit) {
    var downX = 0f
    var downY = 0f
    var dragging = false
    val slop = ViewConfiguration.get(this).scaledTouchSlop

    card.setOnTouchListener { v, ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (!dragging && dy < -slop && abs(dy) > abs(dx)) {
                    dragging = true
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    v.translationY = minOf(dy, 0f)
                    v.alpha = (1f + v.translationY / v.height).coerceIn(0f, 1f)
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    if (v.translationY < -v.height * 0.2f && !isLocked(pkg)) {
                        v.animate()
                            .translationY(-v.height.toFloat())
                            .alpha(0f)
                            .setDuration(150)
                            .withEndAction {
                                saveList(readList().filter { it != pkg })
                                cachedVersion = listVersion
                                closeRealTask(pkg)
                                onRemoved(v)
                            }
                            .start()
                    } else {
                        v.animate().translationY(0f).alpha(1f).setDuration(150).start()
                    }
                } else if (abs(ev.rawX - downX) < slop && abs(ev.rawY - downY) < slop) {
                    openApp(pkg)
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                v.animate().translationY(0f).alpha(1f).setDuration(150).start()
                true
            }
            else -> true
        }
    }
}

private fun stackOffset(a: Float): Float {
    return when {
        a <= 1f -> 0.27f * a
        a <= 2f -> 0.27f + 0.15f * (a - 1f)
        a <= 3f -> 0.42f + 0.105f * (a - 2f)
        else -> 0.525f + 0.05f * (a - 3f)
    }
}

internal fun applyDepth(scroll: HorizontalScrollView, row: LinearLayout, step: Int, cardW: Int) {
    val center = scroll.scrollX + scroll.width / 2f
    for (i in 0 until row.childCount) {
        val c = row.getChildAt(i)
        val dx = (c.left + c.width / 2f) - center
        val a = abs(dx) / step
        val parts = c.tag as? CardParts
        if (dx <= 0f) {
            c.translationX = -stackOffset(a) * cardW - dx
            val s = maxOf(0.55f, 1f - 0.14f * a)
            c.scaleX = s
            c.scaleY = s
            c.translationZ = -a - 0.01f
            parts?.scrim?.alpha = minOf(0.75f, 0.35f * a)
            parts?.header?.alpha = maxOf(0f, 1f - 1.6f * a)
        } else {
            val t = minOf(a, 1f)
            val exit = 1.4f * cardW * t + 0.3f * cardW * maxOf(0f, a - 1f)
            c.translationX = exit - dx
            val s = 1f - 0.06f * t
            c.scaleX = s
            c.scaleY = s
            c.translationZ = -a
            parts?.scrim?.alpha = 0.3f * t
            parts?.header?.alpha = maxOf(0f, 1f - 1.6f * a)
        }
    }
}

internal fun snapWhenIdle(scroll: HorizontalScrollView, row: LinearLayout) {
    var last = Int.MIN_VALUE
    var stable = 0
    val check = object : Runnable {
        override fun run() {
            val x = scroll.scrollX
            if (x == last) {
                stable++
            } else {
                stable = 0
                last = x
            }
            if (stable >= 2) {
                snapToNearest(scroll, row)
            } else {
                scroll.postDelayed(this, 60)
            }
        }
    }
    scroll.postDelayed(check, 60)
}

internal fun snapToNearest(scroll: HorizontalScrollView, row: LinearLayout) {
    if (row.childCount == 0) return
    val center = scroll.scrollX + scroll.width / 2f
    var best = 0f
    var bestDist = Float.MAX_VALUE
    for (i in 0 until row.childCount) {
        val c = row.getChildAt(i)
        val mid = c.left + c.width / 2f
        val dist = abs(mid - center)
        if (dist < bestDist) {
            bestDist = dist
            best = mid
        }
    }
    if (bestDist > 2f) {
        scroll.smoothScrollTo((best - scroll.width / 2f).toInt().coerceAtLeast(0), 0)
    }
}
