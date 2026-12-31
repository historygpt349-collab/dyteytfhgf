package dev.freedive

import android.app.Activity
import android.content.Context
import android.graphics.Insets
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

internal fun compatWeightFont(base: Typeface, weight: Int): Typeface =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(base, weight, false)
    else Typeface.create(base, if (weight >= 560) Typeface.BOLD else Typeface.NORMAL)

internal fun View.compatSetHeading() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
}

internal fun View.compatApplyBlur(radius: Float) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }
}

internal fun compatBarInsets(insets: WindowInsets, includeIme: Boolean = false): Rect {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
            (if (includeIme) WindowInsets.Type.ime() else 0)
        val i = insets.getInsets(types)
        Rect(i.left, i.top, i.right, i.bottom)
    } else {
        @Suppress("DEPRECATION")
        Rect(
            insets.systemWindowInsetLeft,
            insets.systemWindowInsetTop,
            insets.systemWindowInsetRight,
            if (includeIme) insets.systemWindowInsetBottom else insets.stableInsetBottom
        )
    }
}

internal fun compatImeBottom(insets: WindowInsets): Int {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        insets.getInsets(WindowInsets.Type.ime()).bottom
    } else {
        @Suppress("DEPRECATION")
        (insets.systemWindowInsetBottom - insets.stableInsetBottom).coerceAtLeast(0)
    }
}

internal fun compatImeVisible(insets: WindowInsets?): Boolean {
    if (insets == null) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        insets.isVisible(WindowInsets.Type.ime())
    } else {
        @Suppress("DEPRECATION")
        insets.systemWindowInsetBottom > insets.stableInsetBottom + 80
    }
}

internal fun WindowManager.compatBounds(): Rect {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Rect(currentWindowMetrics.bounds)
    } else {
        val out = Rect()
        val pt = android.graphics.Point()
        @Suppress("DEPRECATION")
        defaultDisplay?.getRealSize(pt)
        if (pt.x > 0 && pt.y > 0) out.set(0, 0, pt.x, pt.y)
        else out.set(0, 0, 1080, 1920)
        out
    }
}

internal fun WindowManager.compatSafeArea(): Rect {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val metrics = currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        Rect(metrics.bounds).apply { inset(bars) }
    } else {
        compatBounds()
    }
}

internal fun WindowManager.compatSystemBarRect(): Rect {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val i: Insets = currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars()
        )
        Rect(i.left, i.top, i.right, i.bottom)
    } else {
        Rect()
    }
}

internal fun WindowManager.compatImeWindowBottom(): Int {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
    } else 0
}

internal fun WindowManager.compatImeWindowVisible(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.ime())
    } else false
}

internal fun View.compatShowIme() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        windowInsetsController?.show(WindowInsets.Type.ime())
    } else if (this is EditText) {
        context.getSystemService(InputMethodManager::class.java)
            ?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }
}

internal fun Window.compatPrepareSystemBars(dark: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        decorView.windowInsetsController?.setSystemBarsAppearance(
            if (dark) 0 else appearance,
            appearance
        )
    } else {
        @Suppress("DEPRECATION")
        var flags = decorView.systemUiVisibility
        if (!dark) {
            @Suppress("DEPRECATION")
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        } else {
            @Suppress("DEPRECATION")
            flags = flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                flags = flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
        }
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = flags
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isNavigationBarContrastEnforced = false
    }
    if (Build.VERSION.SDK_INT in Build.VERSION_CODES.R..Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        @Suppress("DEPRECATION")
        setDecorFitsSystemWindows(false)
    }
}

internal fun Context.compatRecommendedTimeout(durationMs: Int): Long {
    val manager = getSystemService(AccessibilityManager::class.java) ?: return durationMs.toLong()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        manager.getRecommendedTimeoutMillis(
            durationMs,
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
        ).toLong()
    } else {
        durationMs.toLong()
    }
}

internal fun Activity.compatSafeSetDecorFitsFalse() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
    }
}

internal fun Context.safeStartActivity(intent: android.content.Intent, onError: (() -> Unit)? = null): Boolean {
    return try {
        if (this !is Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        true
    } catch (_: Throwable) {
        onError?.invoke()
        if (onError == null) {
            runCatching {
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.control_settings_error),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        false
    }
}
