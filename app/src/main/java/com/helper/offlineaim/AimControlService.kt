package com.helper.offlineaim

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class AimControlService : AccessibilityService() {

    companion object {
        var instance: AimControlService? = null
        var sensitivity: Float = 0.45f
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    fun moveAim(deltaX: Float, deltaY: Float) {
        val displayMetrics = resources.displayMetrics
        val startX = displayMetrics.widthPixels * 0.75f
        val startY = displayMetrics.heightPixels * 0.5f

        val endX = (startX + deltaX * sensitivity).coerceIn(100f, displayMetrics.widthPixels - 100f)
        val endY = (startY + deltaY * sensitivity).coerceIn(100f, displayMetrics.heightPixels - 100f)

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 25))
            .build()

        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        instance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }
}
