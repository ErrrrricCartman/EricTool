package com.eric.tool

import android.os.Build
import android.view.View
import android.view.WindowInsets

/** 一个功能当前的状态，三个都是资源 id。 */
data class Status(val title: Int, val hint: Int, val color: Int)

/** targetSdk 35 起强制全屏绘制，需要自己避开状态栏、导航栏和键盘。 */
fun View.padForSystemBars() {
    setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            view.setPadding(
                insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
            )
        }
        insets
    }
}
