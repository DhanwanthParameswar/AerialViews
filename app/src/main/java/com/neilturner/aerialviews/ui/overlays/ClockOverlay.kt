package com.neilturner.aerialviews.ui.overlays

import android.content.Context
import android.util.AttributeSet
import android.widget.TextClock
import androidx.core.widget.TextViewCompat
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.ClockType

class ClockOverlay : TextClock {
    constructor(context: Context?) : super(context)
    constructor(context: Context?, attrs: AttributeSet) : super(context, attrs)
    constructor(context: Context?, attrs: AttributeSet, defStyleAttr: Int) : super(context, attrs, defStyleAttr)

    init {
        TextViewCompat.setTextAppearance(this, R.style.OverlayText)
    }

    // [frame-patch] two-layer (edge + soft) text shadow
    override fun onDraw(canvas: android.graphics.Canvas) {
        DualShadow.draw(this, canvas) { super.onDraw(it) }
    }

    fun updateFormat(format: ClockType?) {
        when (format) {
            ClockType.HOUR_24 -> {
                this.format12Hour = "HH:mm"
                this.format24Hour = "HH:mm"
            }

            ClockType.HOUR_12 -> {
                // [frame-patch] 12-hour clock without AM/PM, like Google's ambient displays
                this.format12Hour = "h:mm"
                this.format24Hour = "h:mm"
            }

            else -> {
                // this.text.toString().lowercase() // maybe add pref? 1:30pm vs 1:30PM
            }
        }
    }

    override fun onDetachedFromWindow() {
        // Fixes a commonly reported crash with this control ?!
        try {
            super.onDetachedFromWindow()
        } catch (e: Exception) {
            // Doesn't matter
        }
    }
}
