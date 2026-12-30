package com.example.duressprivacy

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object VaultPalette {
    val bg = Color.parseColor("#0B111A")
    val surface = Color.parseColor("#131C28")
    val surfaceElevated = Color.parseColor("#192434")
    val inputBg = Color.parseColor("#0E1621")
    val border = Color.parseColor("#243346")
    val borderStrong = Color.parseColor("#32455D")
    val accent = Color.parseColor("#2DD4BF")
    val accentDarkText = Color.parseColor("#042F2E")
    val accentTint = Color.parseColor("#122B2B")
    val accentStroke = Color.parseColor("#1F5450")
    val textPrimary = Color.parseColor("#F1F5F9")
    val textSecondary = Color.parseColor("#94A3B8")
    val textMuted = Color.parseColor("#64748B")
    val dangerBg = Color.parseColor("#2A161B")
    val dangerStroke = Color.parseColor("#5B2630")
    val dangerText = Color.parseColor("#FCA5A5")
    val warningBg = Color.parseColor("#2A2112")
    val warningStroke = Color.parseColor("#5A441D")
    val warningText = Color.parseColor("#FCD34D")
    val successBg = Color.parseColor("#102923")
    val successStroke = Color.parseColor("#1E5649")
    val successText = Color.parseColor("#6EE7B7")
}

fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

fun matchWrap(topMarginDp: Int = 0, bottomMarginDp: Int = 0, context: Context? = null): LinearLayout.LayoutParams {
    val params = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
    if (context != null && (topMarginDp != 0 || bottomMarginDp != 0)) {
        params.topMargin = context.dp(topMarginDp)
        params.bottomMargin = context.dp(bottomMarginDp)
    }
    return params
}

fun roundedDrawable(
    context: Context,
    fillColor: Int,
    radiusDp: Int = 14,
    strokeColor: Int? = null,
    strokeWidthDp: Int = 1
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = context.dp(radiusDp).toFloat()
    setColor(fillColor)
    if (strokeColor != null) {
        setStroke(context.dp(strokeWidthDp), strokeColor)
    }
}

fun rippleRounded(
    context: Context,
    fillColor: Int,
    rippleColor: Int,
    radiusDp: Int = 14,
    strokeColor: Int? = null
): RippleDrawable = RippleDrawable(
    ColorStateList.valueOf(rippleColor),
    roundedDrawable(context, fillColor, radiusDp, strokeColor),
    roundedDrawable(context, Color.WHITE, radiusDp)
)

fun configureSystemBars(window: Window) {
    runCatching {
        @Suppress("DEPRECATION")
        window.statusBarColor = VaultPalette.bg
    }
    runCatching {
        @Suppress("DEPRECATION")
        window.navigationBarColor = VaultPalette.bg
    }
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Build.VERSION.SDK_INT < 35) {
                @Suppress("DEPRECATION")
                window.setDecorFitsSystemWindows(false)
            }
            window.insetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
    }
}

fun applySystemInsets(target: View, baseHorizontalDp: Int = 20, baseVerticalDp: Int = 18) {
    val ctx = target.context
    val baseH = ctx.dp(baseHorizontalDp)
    val baseV = ctx.dp(baseVerticalDp)
    target.setPadding(baseH, baseV, baseH, baseV)
    target.setOnApplyWindowInsetsListener { view, insets ->
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(
                    baseH + sys.left,
                    baseV + sys.top,
                    baseH + sys.right,
                    baseV + sys.bottom
                )
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    baseH + insets.systemWindowInsetLeft,
                    baseV + insets.systemWindowInsetTop,
                    baseH + insets.systemWindowInsetRight,
                    baseV + insets.systemWindowInsetBottom
                )
            }
        }
        insets
    }
    if (target.isAttachedToWindow) {
        target.requestApplyInsets()
    }
}

fun makeCard(context: Context, paddingDp: Int = 16): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    background = roundedDrawable(
        context,
        VaultPalette.surface,
        radiusDp = 16,
        strokeColor = VaultPalette.border
    )
    val p = context.dp(paddingDp)
    setPadding(p, p, p, p)
}

fun makeBadge(
    context: Context,
    text: String,
    bgColor: Int,
    strokeColor: Int,
    textColor: Int
): TextView = TextView(context).apply {
    this.text = text
    textSize = 11f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    letterSpacing = 0.06f
    setTextColor(textColor)
    background = roundedDrawable(context, bgColor, radiusDp = 20, strokeColor = strokeColor)
    setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
}

fun makeIconCircle(context: Context, iconRes: Int, sizeDp: Int = 60, tintColor: Int = VaultPalette.accent): FrameLayout =
    FrameLayout(context).apply {
        val size = context.dp(sizeDp)
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(VaultPalette.accentTint)
            setStroke(context.dp(1), VaultPalette.accentStroke)
        }
        addView(ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(tintColor)
            val pad = context.dp(sizeDp / 4)
            setPadding(pad, pad, pad, pad)
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        ))
    }

fun makeFieldLabel(context: Context, text: String): TextView = TextView(context).apply {
    this.text = text
    textSize = 12f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    letterSpacing = 0.04f
    setTextColor(VaultPalette.textSecondary)
    setPadding(context.dp(2), context.dp(10), 0, context.dp(6))
}

fun makePinField(context: Context, hint: String, imeAction: Int = EditorInfo.IME_ACTION_NEXT): EditText =
    EditText(context).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        imeOptions = imeAction or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isSaveEnabled = false
        setSingleLine(true)
        filters = arrayOf(InputFilter.LengthFilter(VaultCrypto.MAX_PIN_LENGTH))
        textSize = 17f
        letterSpacing = 0.14f
        setTextColor(VaultPalette.textPrimary)
        setHintTextColor(VaultPalette.textMuted)
        val states = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                roundedDrawable(context, VaultPalette.inputBg, radiusDp = 12, strokeColor = VaultPalette.accent, strokeWidthDp = 2)
            )
            addState(
                intArrayOf(),
                roundedDrawable(context, VaultPalette.inputBg, radiusDp = 12, strokeColor = VaultPalette.borderStrong, strokeWidthDp = 1)
            )
        }
        background = states
        setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        minimumHeight = context.dp(50)
    }

fun makePrimaryButton(context: Context, label: String, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(VaultPalette.accentDarkText)
        background = rippleRounded(context, VaultPalette.accent, 0x33000000, radiusDp = 13)
        stateListAnimator = null
        minimumHeight = context.dp(50)
        setPadding(context.dp(18), context.dp(12), context.dp(18), context.dp(12))
        setOnClickListener { onClick() }
    }

fun makeSecondaryButton(context: Context, label: String, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(VaultPalette.textPrimary)
        background = rippleRounded(
            context,
            VaultPalette.surfaceElevated,
            0x22FFFFFF,
            radiusDp = 13,
            strokeColor = VaultPalette.borderStrong
        )
        stateListAnimator = null
        minimumHeight = context.dp(46)
        setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
        setOnClickListener { onClick() }
    }

fun makeDangerButton(context: Context, label: String, compact: Boolean = false, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        isAllCaps = false
        textSize = if (compact) 13f else 14f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(VaultPalette.dangerText)
        background = rippleRounded(
            context,
            VaultPalette.dangerBg,
            0x33FCA5A5,
            radiusDp = if (compact) 10 else 13,
            strokeColor = VaultPalette.dangerStroke
        )
        stateListAnimator = null
        minimumHeight = context.dp(if (compact) 38 else 46)
        minimumWidth = 0
        setPadding(context.dp(if (compact) 12 else 16), context.dp(if (compact) 6 else 10), context.dp(if (compact) 12 else 16), context.dp(if (compact) 6 else 10))
        setOnClickListener { onClick() }
    }
