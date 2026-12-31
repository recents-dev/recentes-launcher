package dev.recents.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

private const val FLING_FACTOR = 0.4f

private class SlowScrollView(context: Context) : HorizontalScrollView(context) {
    override fun fling(velocityX: Int) {
        super.fling((velocityX * FLING_FACTOR).toInt())
    }
}

private const val VEIL_ALPHA = 235
private const val PROMOTE_DELAY = 40L
private const val PROMOTE_TIME = 100L

private class StagedFrame(context: Context) : FrameLayout(context) {
    var inner: View? = null
    var layer: FrameLayout? = null
    var extra: View? = null
    private var animator: ValueAnimator? = null
    private val promote = Runnable { startPromotion() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        background?.alpha = VEIL_ALPHA
        extra?.animate()?.cancel()
        extra?.alpha = VEIL_ALPHA / 255f
        layer?.visibility = View.GONE
        layer?.removeAllViews()
        inner?.animate()?.cancel()
        inner?.alpha = 0f
        removeCallbacks(promote)
        postDelayed(promote, PROMOTE_DELAY)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(promote)
        animator?.cancel()
        inner?.animate()?.cancel()
        extra?.animate()?.cancel()
        super.onDetachedFromWindow()
    }

    private fun startPromotion() {
        inner?.animate()?.alpha(1f)?.setDuration(PROMOTE_TIME)?.start()
        extra?.animate()?.alpha(1f)?.setDuration(PROMOTE_TIME)?.start()
        val bg = background ?: return
        animator?.cancel()
        animator = ValueAnimator.ofInt(VEIL_ALPHA, 255).apply {
            duration = PROMOTE_TIME
            addUpdateListener { bg.alpha = it.animatedValue as Int }
            start()
        }
    }
}

private fun vignetteBackground(): ShapeDrawable {
    val factory = object : ShapeDrawable.ShaderFactory() {
        override fun resize(width: Int, height: Int): Shader {
            val cx = width / 2f
            val cy = height * 0.45f
            val r = width * 0.52f
            val shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Color.parseColor("#FF45484E"),
                    Color.parseColor("#FF24262A"),
                    Color.parseColor("#FF000000")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            val m = Matrix()
            m.setScale(1f, (height * 0.5f) / r, cx, cy)
            shader.setLocalMatrix(m)
            return shader
        }
    }
    return ShapeDrawable(RectShape()).apply { shaderFactory = factory }
}

internal fun RecentsService.buildOverlayView(screenW: Int, screenH: Int): View {
    val matchP = FrameLayout.LayoutParams.MATCH_PARENT
    val wrapP = FrameLayout.LayoutParams.WRAP_CONTENT

    val cardW = (screenW * 0.65f).toInt()
    val cardH = (cardW * 2.11f).toInt()
    val iconSize = dp(48)
    val headerH = dp(56)
    val pageH = cardH + headerH
    val step = (cardW * 0.95f).toInt()
    val slot = (step - cardW) / 2
    val sidePad = (screenW - step) / 2

    val root = StagedFrame(this).apply {
        background = vignetteBackground()
        clipChildren = false
        setOnClickListener { goHome() }
    }

    val homeBmp = Thumbs.home
    val wall = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        if (homeBmp != null) setImageBitmap(homeBmp)
        visibility = if (homeBmp != null) View.VISIBLE else View.GONE
    }
    val dim = View(this).apply { setBackgroundColor(Color.parseColor("#73000000")) }
    val wallGroup = FrameLayout(this).apply {
        visibility = if (homeBmp != null) View.VISIBLE else View.GONE
    }
    wallGroup.addView(wall, FrameLayout.LayoutParams(matchP, matchP))
    wallGroup.addView(dim, FrameLayout.LayoutParams(matchP, matchP))
    root.addView(wallGroup, FrameLayout.LayoutParams(matchP, matchP))
    root.extra = wallGroup
    Thumbs.wall = wall
    Thumbs.wallGroup = wallGroup

    val content = FrameLayout(this).apply { clipChildren = false }
    root.addView(content, FrameLayout.LayoutParams(matchP, matchP))
    root.inner = content

    val menuLayer = FrameLayout(this).apply {
        visibility = View.GONE
        setBackgroundColor(Color.parseColor("#55000000"))
        setOnClickListener {
            visibility = View.GONE
            removeAllViews()
        }
    }
    root.addView(menuLayer, FrameLayout.LayoutParams(matchP, matchP))
    root.layer = menuLayer

    val empty = TextView(this).apply {
        text = "Nenhum app recente"
        setTextColor(Color.parseColor("#B0B0B5"))
        textSize = 18f
        gravity = Gravity.CENTER
        visibility = View.GONE
    }

    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
        setPadding(sidePad, 0, sidePad, 0)
        setOnClickListener { goHome() }
    }

    val scroll = SlowScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
        setOnClickListener { goHome() }
        addView(row, FrameLayout.LayoutParams(wrapP, matchP))
    }

    fun updateEmpty() {
        empty.visibility = if (row.childCount == 0) View.VISIBLE else View.GONE
    }

    val pkgs = readList()
        .filter { isLaunchable(it) }
        .reversed()
    for (pkg in pkgs) {
        row.addView(
            buildCard(pkg, cardW, cardH, iconSize, headerH, slot, { p, pg -> showAppMenu(menuLayer, pg, p) }) { v ->
                row.removeView(v)
                updateEmpty()
                scroll.post { applyDepth(scroll, row, step, cardW) }
            }
        )
    }
    updateEmpty()

    scroll.setOnScrollChangeListener { _, _, _, _, _ ->
        applyDepth(scroll, row, step, cardW)
    }
    scroll.setOnTouchListener { _, ev ->
        if (ev.actionMasked == MotionEvent.ACTION_UP ||
            ev.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            snapWhenIdle(scroll, row)
        }
        false
    }
    scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (needsScroll && row.width > 0) {
            needsScroll = false
            scroll.scrollTo(row.width, 0)
        }
        applyDepth(scroll, row, step, cardW)
    }
    scrollRef = scroll
    rowRef = row
    contentRef = content

    val clearBtn = TextView(this).apply {
        text = "Fechar tudo"
        setTextColor(Color.WHITE)
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(26).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(1), Color.parseColor("#66FFFFFF"))
        }
        setOnClickListener {
            closeAllUnlocked()
            postDelayed({ goHome() }, 250)
        }
    }

    content.addView(empty, FrameLayout.LayoutParams(wrapP, wrapP, Gravity.CENTER))
    content.addView(
        scroll,
        FrameLayout.LayoutParams(matchP, pageH).apply {
            topMargin = (screenH * 0.15f).toInt() - headerH
        }
    )
    content.addView(
        clearBtn,
        FrameLayout.LayoutParams(
            (screenW * 0.46f).toInt(),
            dp(44),
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = (screenH * 0.11f).toInt()
        }
    )
    return root
}
