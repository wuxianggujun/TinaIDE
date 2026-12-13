package com.wuxianggujun.tinaide.ai.ui.pages.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.geometry.Rect
import java.io.File
import kotlin.math.roundToInt

/** Robolectric has no window compositor; draw the actual Compose host into a software canvas. */
internal fun saveChatComponentScreenshot(view: View, bounds: Rect, output: File) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    try {
        view.draw(Canvas(bitmap))
        val component = Bitmap.createBitmap(
            bitmap,
            bounds.left.roundToInt(),
            bounds.top.roundToInt(),
            bounds.width.roundToInt(),
            bounds.height.roundToInt(),
        )
        try {
            checkNotNull(output.parentFile).mkdirs()
            output.outputStream().use {
                check(component.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            if (component !== bitmap) component.recycle()
        }
    } finally {
        bitmap.recycle()
    }
}
