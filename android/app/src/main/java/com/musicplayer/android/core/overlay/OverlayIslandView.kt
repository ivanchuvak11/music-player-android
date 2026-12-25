package com.musicplayer.android.core.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import coil.Coil
import coil.request.ImageRequest
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.theme.DarkRefTheme
import kotlin.math.abs
import kotlin.math.sin

internal object IslandMetrics {
    const val COLLAPSED_WIN_W_DP = 180
    const val COLLAPSED_WIN_H_DP = 38
    const val EXPANDED_WIN_W_DP = 358
    const val EXPANDED_WIN_H_DP = 76

    const val COLLAPSED_CARD_W_DP = 176
    const val COLLAPSED_CARD_H_DP = 32
    const val EXPANDED_CARD_W_DP = 348
    const val EXPANDED_CARD_H_DP = 64
    const val TOP_MARGIN_DP = 3
    const val TOP_WINDOW_OFFSET_DP = 8
}

private const val ISLAND_TEXT_PRIMARY = 0xFFF3EFE6.toInt()
private const val ISLAND_TEXT_SECONDARY = 0xFFA09E97.toInt()
private const val ISLAND_DARK_BG = 0xFF0C0D12.toInt()
private const val ISLAND_BG_TOP = 0xF21B1E2B.toInt()
private const val ISLAND_BG_BOTTOM = 0xF511131C.toInt()
private val ISLAND_DEFAULT_ACCENT = Color.parseColor("#00E676")
private val ISLAND_DEFAULT_CYAN = Color.parseColor("#6AA6A0")

internal fun resolveIslandAccentColors(): Pair<Int, Int> {
    val accent = try {
        DarkRefTheme.AccentMint.toArgb()
    } catch (_: Throwable) {
        ISLAND_DEFAULT_ACCENT
    }
    val cyan = try {
        DarkRefTheme.AccentCyan.toArgb()
    } catch (_: Throwable) {
        ISLAND_DEFAULT_CYAN
    }
    return accent to cyan
}

private fun createIslandPlaceholderArt(): GradientDrawable {
    return GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#6C5CE7"), ISLAND_DEFAULT_CYAN)
    ).apply {
        shape = GradientDrawable.OVAL
    }
}

private fun createCircularArtView(context: Context, sizePx: Int): ImageView {
    return ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        setImageDrawable(createIslandPlaceholderArt())
    }
}

@SuppressLint("ClickableViewAccessibility")
private fun attachSwipeUpToDismiss(target: View, density: Float, onDismiss: () -> Unit) {
    val thresholdPx = 36f * density
    var startY = 0f
    var dismissed = false
    target.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = event.rawY
                dismissed = false
                false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - startY
                if (!dismissed && dy < -thresholdPx) {
                    dismissed = true
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consumed = dismissed || abs(event.rawY - startY) > thresholdPx
                dismissed = false
                consumed
            }
            else -> false
        }
    }
}

/**
 * Постійне компактне вікно (180×38dp, ширина НІКОЛИ не змінюється).
 * У спокійному стані видно саме його — прозорі краї не блокують кліки в іграх та TikTok.
 */
@SuppressLint("ViewConstructor")
class CollapsedIslandTouchView(
    context: Context,
    private val onExpandRequest: () -> Unit,
    private val onDismiss: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val card: LinearLayout
    private val artView: ImageView
    private val titleView: TextView
    private val eqView: IslandEqBarsView
    private var isPlayingState = false
    private var animationsPaused = false
    private var lastArtworkUrl: String? = null
    private var lastAccentColor = 0

    init {
        val cardW = dp(IslandMetrics.COLLAPSED_CARD_W_DP)
        val cardH = dp(IslandMetrics.COLLAPSED_CARD_H_DP)
        card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(9), dp(4))
            layoutParams = LayoutParams(cardW, cardH, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(IslandMetrics.TOP_MARGIN_DP)
            }
            setOnClickListener { onExpandRequest() }
            attachSwipeUpToDismiss(this, density, onDismiss)
        }

        artView = createCircularArtView(context, dp(24))
        titleView = TextView(context).apply {
            setTextColor(ISLAND_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Острівець"
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        eqView = IslandEqBarsView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(12))
        }

        card.addView(artView)
        card.addView(titleView)
        card.addView(eqView)
        addView(card)

        applyTheme(forceStroke = true)
    }

    fun render(track: AudioTrack?, isPlaying: Boolean) {
        val playingChanged = isPlaying != isPlayingState
        isPlayingState = isPlaying
        applyTheme(forceStroke = playingChanged)

        titleView.text = track?.title?.takeIf { it.isNotBlank() } ?: "Острівець"

        val url = track?.artworkUrl
        if (url != lastArtworkUrl) {
            lastArtworkUrl = url
            if (url.isNullOrBlank()) {
                artView.setImageDrawable(createIslandPlaceholderArt())
            } else {
                Coil.imageLoader(context).enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(dp(48))
                        .crossfade(false)
                        .target(artView)
                        .build()
                )
            }
        }
        updateEq()
    }

    fun setAnimationsPaused(paused: Boolean) {
        animationsPaused = paused
        updateEq()
    }

    fun setCardVisible(visible: Boolean) {
        card.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        card.alpha = if (visible) 1f else 0f
        updateEq()
    }

    fun release() {
        eqView.setActive(false)
    }

    private fun updateEq() {
        eqView.setActive(isPlayingState && !animationsPaused && visibility == View.VISIBLE && card.visibility == View.VISIBLE)
    }

    private fun applyTheme(forceStroke: Boolean) {
        val (accent, cyan) = resolveIslandAccentColors()
        if (accent == lastAccentColor && !forceStroke) return
        lastAccentColor = accent

        val strokeColor = Color.argb(
            if (isPlayingState) 82 else 46,
            Color.red(accent),
            Color.green(accent),
            Color.blue(accent)
        )
        card.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(ISLAND_BG_TOP, ISLAND_BG_BOTTOM)
        ).apply {
            cornerRadius = dp(IslandMetrics.COLLAPSED_CARD_H_DP).toFloat() / 2f
            setStroke(maxOf(1, (1f * density).toInt()), strokeColor)
        }
        eqView.setColors(cyan, accent)
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressFeedback(visual: View, touchTarget: View = visual) {
        touchTarget.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    visual.alpha = 0.65f
                    visual.scaleX = 0.90f
                    visual.scaleY = 0.90f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    visual.alpha = 1f
                    visual.scaleX = 1f
                    visual.scaleY = 1f
                }
            }
            false
        }
    }
}

/**
 * Постійне розгорнуте/анімаційне вікно (356×74dp, ширина НІКОЛИ не змінюється!).
 * Коли згорнуто — має FLAG_NOT_TOUCHABLE та INVISIBLE, тож 0% блокування кліків і 0% GPU.
 * При тапі по компактному вікну миттєво підхоплює ті самі пікселі (t = 0f -> 176×32dp по центру)
 * і плавно морфить до 344×62dp (300мс), тому стрибків ±82dp на HyperOS НЕ МОЖЕ бути фізично.
 */
@SuppressLint("ViewConstructor")
class OverlayIslandView(
    context: Context,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onOpenApp: () -> Unit,
    private val onDismiss: () -> Unit,
    private val onCollapseFinished: () -> Unit,
    private val onExpandStarted: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val morphInterpolator = PathInterpolator(0.20f, 0.85f, 0.25f, 1.0f)

    private val collapsedW = dp(IslandMetrics.COLLAPSED_CARD_W_DP)
    private val collapsedH = dp(IslandMetrics.COLLAPSED_CARD_H_DP)
    private val expandedW = dp(IslandMetrics.EXPANDED_CARD_W_DP)
    private val expandedH = dp(IslandMetrics.EXPANDED_CARD_H_DP)
    private val topMarginPx = dp(IslandMetrics.TOP_MARGIN_DP)

    private val backdropView: MorphingBackdropView
    private val collapsedMirror: LinearLayout
    private val expandedCard: LinearLayout

    private val mirrorArt: ImageView
    private val mirrorTitle: TextView
    private val mirrorEq: IslandEqBarsView

    private val expandedArt: ImageView
    private val expandedTitle: TextView
    private val expandedArtist: TextView
    private val progressTrack: ProgressBarView
    private val prevBtn: FrameLayout
    private val playBtn: FrameLayout
    private val playCircle: View
    private val playIcon: IslandIconView
    private val nextBtn: FrameLayout
    private val closeBtn: FrameLayout

    private var morphAnimator: ValueAnimator? = null
    private var morphProgress = 0f
    private var isExpanded = false
    private var isPlayingState = false
    private var lastArtworkUrl: String? = null
    private var lastAccentColor = 0
    private val autoCollapseRunnable = Runnable { collapse() }

    init {
        clipChildren = false
        clipToPadding = false
        visibility = View.INVISIBLE

        backdropView = MorphingBackdropView(
            context = context,
            collapsedW = collapsedW.toFloat(),
            collapsedH = collapsedH.toFloat(),
            expandedW = expandedW.toFloat(),
            expandedH = expandedH.toFloat(),
            topMarginPx = topMarginPx.toFloat(),
            strokeWidthPx = maxOf(1f, 1f * density)
        ).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(backdropView)

        // Точна копія згорнутої капсули для безшовної передачі естафети при t = 0f
        collapsedMirror = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(9), dp(4))
            layoutParams = LayoutParams(collapsedW, collapsedH, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = topMarginPx
            }
        }
        mirrorArt = createCircularArtView(context, dp(24))
        mirrorTitle = TextView(context).apply {
            setTextColor(ISLAND_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Острівець"
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        mirrorEq = IslandEqBarsView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(12))
        }
        collapsedMirror.addView(mirrorArt)
        collapsedMirror.addView(mirrorTitle)
        collapsedMirror.addView(mirrorEq)

        // Розгорнута капсула (контент поверх спільного MorphingBackdropView)
        expandedCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(6), dp(5))
            pivotX = expandedW / 2f
            pivotY = expandedH / 2f
            layoutParams = LayoutParams(expandedW, expandedH, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = topMarginPx
            }
            setOnClickListener { /* перехоплення кліків */ }
            attachSwipeUpToDismiss(this, density, onDismiss)
        }

        expandedArt = createCircularArtView(context, dp(46)).apply {
            setOnClickListener { collapse() }
        }

        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
            setOnClickListener {
                resetAutoCollapse()
                onOpenApp()
            }
        }
        expandedTitle = TextView(context).apply {
            setTextColor(ISLAND_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Нічого не грає"
        }
        expandedArtist = TextView(context).apply {
            setTextColor(ISLAND_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Відкрий застосунок"
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(1)
            }
        }
        progressTrack = ProgressBarView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply {
                topMargin = dp(4)
            }
        }
        textColumn.addView(expandedTitle)
        textColumn.addView(expandedArtist)
        textColumn.addView(progressTrack)

        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val prevIcon = IslandIconView(context, IslandIconView.Kind.PREV, ISLAND_TEXT_PRIMARY).apply {
            layoutParams = LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        prevBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(52))
            contentDescription = "Попередній"
            addView(prevIcon)
            attachPressFeedback(this)
            setOnClickListener {
                resetAutoCollapse()
                onPrevious()
            }
        }

        playIcon = IslandIconView(context, IslandIconView.Kind.PLAY, ISLAND_DARK_BG).apply {
            layoutParams = LayoutParams(dp(21), dp(21), Gravity.CENTER)
        }
        playCircle = FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(40), dp(40), Gravity.CENTER)
            addView(playIcon)
        }
        playBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(52))
            contentDescription = "Грати / Пауза"
            addView(playCircle)
            attachPressFeedback(playCircle, this)
            setOnClickListener {
                resetAutoCollapse()
                onPlayPause()
            }
        }

        val nextIcon = IslandIconView(context, IslandIconView.Kind.NEXT, ISLAND_TEXT_PRIMARY).apply {
            layoutParams = LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        nextBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(52))
            contentDescription = "Наступний"
            addView(nextIcon)
            attachPressFeedback(this)
            setOnClickListener {
                resetAutoCollapse()
                onNext()
            }
        }

        val closeIcon = IslandIconView(context, IslandIconView.Kind.CLOSE, ISLAND_TEXT_SECONDARY).apply {
            layoutParams = LayoutParams(dp(17), dp(17), Gravity.CENTER)
        }
        closeBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(52)).apply {
                marginStart = dp(2)
            }
            contentDescription = "Сховати острівець"
            addView(closeIcon)
            attachPressFeedback(this)
            setOnClickListener { onDismiss() }
        }

        controlsRow.addView(prevBtn)
        controlsRow.addView(playBtn)
        controlsRow.addView(nextBtn)
        controlsRow.addView(closeBtn)

        expandedCard.addView(expandedArt)
        expandedCard.addView(textColumn)
        expandedCard.addView(controlsRow)

        addView(collapsedMirror)
        addView(expandedCard)

        applyThemeAccent(forceStroke = true)
        applyMorphProgress(0f)
    }

    fun render(
        track: AudioTrack?,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        hasPrev: Boolean,
        hasNext: Boolean
    ) {
        val playingChanged = isPlaying != isPlayingState
        isPlayingState = isPlaying
        applyThemeAccent(forceStroke = playingChanged)

        val title = track?.title?.takeIf { it.isNotBlank() } ?: "Нічого не грає"
        val artist = track?.artist?.takeIf { it.isNotBlank() } ?: "Відкрий застосунок"
        mirrorTitle.text = if (track != null) title else "Острівець"
        expandedTitle.text = title
        expandedArtist.text = artist

        val progress = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        progressTrack.setProgress(progress)

        playIcon.setKind(if (isPlaying) IslandIconView.Kind.PAUSE else IslandIconView.Kind.PLAY)
        prevBtn.isEnabled = hasPrev
        prevBtn.alpha = if (hasPrev) 1f else 0.35f
        nextBtn.isEnabled = hasNext
        nextBtn.alpha = if (hasNext) 1f else 0.35f

        val url = track?.artworkUrl
        if (url != lastArtworkUrl) {
            lastArtworkUrl = url
            if (url.isNullOrBlank()) {
                val placeholder = createIslandPlaceholderArt()
                mirrorArt.setImageDrawable(placeholder)
                expandedArt.setImageDrawable(placeholder)
            } else {
                val loader = Coil.imageLoader(context)
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(dp(48))
                        .crossfade(false)
                        .target(mirrorArt)
                        .build()
                )
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(dp(96))
                        .crossfade(false)
                        .target(expandedArt)
                        .build()
                )
            }
        }
    }

    fun expand() {
        if (isExpanded) return
        isExpanded = true
        mainHandler.removeCallbacks(autoCollapseRunnable)

        onExpandStarted()
        applyMorphProgress(0f)
        visibility = View.VISIBLE
        animateMorph(target = 1f, durationMs = EXPAND_DURATION_MS)
        resetAutoCollapse()
    }

    fun collapse() {
        if (!isExpanded) return
        isExpanded = false
        mainHandler.removeCallbacks(autoCollapseRunnable)
        animateMorph(target = 0f, durationMs = COLLAPSE_DURATION_MS)
    }

    fun forceCollapseImmediate() {
        isExpanded = false
        mainHandler.removeCallbacks(autoCollapseRunnable)
        morphAnimator?.cancel()
        applyMorphProgress(0f)
        visibility = View.INVISIBLE
    }

    private fun animateMorph(target: Float, durationMs: Long) {
        morphAnimator?.cancel()
        val start = morphProgress
        val distance = abs(target - start)
        if (distance < 0.001f) {
            applyMorphProgress(target)
            if (target == 0f) {
                visibility = View.INVISIBLE
                onCollapseFinished()
            }
            return
        }
        morphAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = (durationMs * distance).toLong().coerceAtLeast(120L)
            interpolator = morphInterpolator
            addUpdateListener { anim ->
                applyMorphProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && target == 0f && !isExpanded) {
                        visibility = View.INVISIBLE
                        onCollapseFinished()
                    }
                }
            })
            start()
        }
    }

    private fun applyMorphProgress(t: Float) {
        morphProgress = t.coerceIn(0f, 1f)
        backdropView.setProgress(morphProgress)

        val collapsedAlpha = (1f - morphProgress * 3.2f).coerceIn(0f, 1f)
        val expandedAlpha = ((morphProgress - 0.36f) / 0.64f).coerceIn(0f, 1f)
        val contentScale = 0.88f + 0.12f * expandedAlpha

        collapsedMirror.alpha = collapsedAlpha
        collapsedMirror.visibility = if (collapsedAlpha > 0.01f) View.VISIBLE else View.INVISIBLE

        expandedCard.alpha = expandedAlpha
        expandedCard.scaleX = contentScale
        expandedCard.scaleY = contentScale
        expandedCard.visibility = if (expandedAlpha > 0.01f) View.VISIBLE else View.INVISIBLE
        expandedCard.isEnabled = morphProgress > 0.75f
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        morphAnimator?.cancel()
        morphAnimator = null
        mirrorEq.setActive(false)
    }

    private fun resetAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded) {
            mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_MS)
        }
    }

    private fun applyThemeAccent(forceStroke: Boolean) {
        val (accent, cyan) = resolveIslandAccentColors()
        if (accent == lastAccentColor && !forceStroke) return
        lastAccentColor = accent

        val strokeColor = Color.argb(
            if (isPlayingState) 82 else 46,
            Color.red(accent),
            Color.green(accent),
            Color.blue(accent)
        )
        backdropView.setStrokeColor(strokeColor)
        playCircle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
        }
        progressTrack.setColors(accent, cyan)
        mirrorEq.setColors(cyan, accent)
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressFeedback(visual: View, touchTarget: View = visual) {
        touchTarget.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    visual.alpha = 0.65f
                    visual.scaleX = 0.90f
                    visual.scaleY = 0.90f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    visual.alpha = 1f
                    visual.scaleX = 1f
                    visual.scaleY = 1f
                }
            }
            false
        }
    }

    private class MorphingBackdropView(
        context: Context,
        private val collapsedW: Float,
        private val collapsedH: Float,
        private val expandedW: Float,
        private val expandedH: Float,
        private val topMarginPx: Float,
        private val strokeWidthPx: Float
    ) : View(context) {
        private var progress = 0f
        private val rect = RectF()
        private var lastTop = -1f
        private var lastBottom = -1f
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = Color.argb(46, 0, 230, 118)
        }

        fun setProgress(value: Float) {
            progress = value.coerceIn(0f, 1f)
            invalidate()
        }

        fun setStrokeColor(color: Int) {
            if (strokePaint.color != color) {
                strokePaint.color = color
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val viewW = width.toFloat()
            if (viewW <= 0f) return

            val curW = collapsedW + (expandedW - collapsedW) * progress
            val curH = collapsedH + (expandedH - collapsedH) * progress
            val left = (viewW - curW) / 2f
            val top = topMarginPx
            val right = left + curW
            val bottom = top + curH
            val radius = curH / 2f

            if (lastTop != top || lastBottom != bottom) {
                lastTop = top
                lastBottom = bottom
                fillPaint.shader = LinearGradient(
                    0f, top, 0f, bottom,
                    ISLAND_BG_TOP, ISLAND_BG_BOTTOM,
                    Shader.TileMode.CLAMP
                )
            }

            rect.set(left, top, right, bottom)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            val halfStroke = strokeWidthPx / 2f
            rect.inset(halfStroke, halfStroke)
            canvas.drawRoundRect(rect, radius - halfStroke, radius - halfStroke, strokePaint)
        }
    }

    private class ProgressBarView(context: Context) : View(context) {
        private var progress = 0f
        private var startColor = ISLAND_DEFAULT_ACCENT
        private var endColor = ISLAND_DEFAULT_CYAN
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x29FFFFFF }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var lastW = 0

        fun setProgress(value: Float) {
            val clamped = value.coerceIn(0f, 1f)
            if (abs(clamped - progress) >= 0.002f) {
                progress = clamped
                invalidate()
            }
        }

        fun setColors(start: Int, end: Int) {
            startColor = start
            endColor = end
            lastW = 0
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, bgPaint)
            val fw = w * progress
            if (fw > 0.5f) {
                if (lastW != width) {
                    lastW = width
                    fillPaint.shader = LinearGradient(0f, 0f, w, 0f, startColor, endColor, Shader.TileMode.CLAMP)
                }
                rect.set(0f, 0f, fw, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        }
    }

    private class IslandIconView(
        context: Context,
        private var kind: Kind,
        private var tintColor: Int
    ) : View(context) {
        enum class Kind { PLAY, PAUSE, NEXT, PREV, CLOSE }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tintColor
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        fun setKind(newKind: Kind) {
            if (kind != newKind) {
                kind = newKind
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val s = minOf(w, h)
            paint.color = tintColor
            paint.style = Paint.Style.FILL

            when (kind) {
                Kind.PLAY -> {
                    val r = s * 0.34f
                    path.reset()
                    path.moveTo(cx - r * 0.65f, cy - r)
                    path.lineTo(cx + r * 1.05f, cy)
                    path.lineTo(cx - r * 0.65f, cy + r)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Kind.PAUSE -> {
                    val barW = s * 0.16f
                    val barH = s * 0.56f
                    val gap = s * 0.14f
                    canvas.drawRoundRect(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f, barW / 2f, barW / 2f, paint)
                    canvas.drawRoundRect(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f, barW / 2f, barW / 2f, paint)
                }
                Kind.NEXT -> {
                    val triW = s * 0.42f
                    val triH = s * 0.50f
                    val gap = s * 0.04f
                    val barW = s * 0.09f
                    val totalW = triW + gap + barW
                    val left = cx - totalW / 2f
                    path.reset()
                    path.moveTo(left, cy - triH / 2f)
                    path.lineTo(left + triW, cy)
                    path.lineTo(left, cy + triH / 2f)
                    path.close()
                    canvas.drawPath(path, paint)
                    val barLeft = left + triW + gap
                    canvas.drawRoundRect(barLeft, cy - triH / 2f, barLeft + barW, cy + triH / 2f, barW / 2f, barW / 2f, paint)
                }
                Kind.PREV -> {
                    val triW = s * 0.42f
                    val triH = s * 0.50f
                    val gap = s * 0.04f
                    val barW = s * 0.09f
                    val totalW = barW + gap + triW
                    val left = cx - totalW / 2f
                    canvas.drawRoundRect(left, cy - triH / 2f, left + barW, cy + triH / 2f, barW / 2f, barW / 2f, paint)
                    val triLeft = left + barW + gap
                    path.reset()
                    path.moveTo(triLeft + triW, cy - triH / 2f)
                    path.lineTo(triLeft, cy)
                    path.lineTo(triLeft + triW, cy + triH / 2f)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Kind.CLOSE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.085f
                    val r = s * 0.20f
                    canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint)
                    canvas.drawLine(cx + r, cy - r, cx - r, cy + r, paint)
                }
            }
        }
    }

    companion object {
        private const val EXPAND_DURATION_MS = 300L
        private const val COLLAPSE_DURATION_MS = 260L
        private const val AUTO_COLLAPSE_MS = 6000L
    }
}

internal class IslandEqBarsView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var topColor = ISLAND_DEFAULT_CYAN
    private var bottomColor = ISLAND_DEFAULT_ACCENT
    private var phase = 0f
    private var isActive = false
    private var animator: ValueAnimator? = null
    private val rect = RectF()
    private var lastH = 0
    private val staticLevels = floatArrayOf(0.32f, 0.58f, 0.42f, 0.30f)

    fun setColors(top: Int, bottom: Int) {
        topColor = top
        bottomColor = bottom
        lastH = 0
        invalidate()
    }

    fun setActive(active: Boolean) {
        if (active == isActive) return
        isActive = active
        if (active) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                    duration = 1400L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        invalidate()
                    }
                }
            }
            animator?.start()
        } else {
            animator?.cancel()
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (lastH != height) {
            lastH = height
            paint.shader = LinearGradient(0f, 0f, 0f, h, topColor, bottomColor, Shader.TileMode.CLAMP)
        }
        val barCount = 4
        val gap = w * 0.14f
        val barW = (w - gap * (barCount - 1)) / barCount
        val r = barW / 2f
        for (i in 0 until barCount) {
            val fraction = if (isActive) {
                val s = sin(phase + i * 1.15f).toFloat()
                0.30f + 0.70f * ((s + 1f) * 0.5f)
            } else {
                staticLevels[i]
            }
            val barH = (h * fraction).coerceAtLeast(barW)
            val left = i * (barW + gap)
            rect.set(left, h - barH, left + barW, h)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}
