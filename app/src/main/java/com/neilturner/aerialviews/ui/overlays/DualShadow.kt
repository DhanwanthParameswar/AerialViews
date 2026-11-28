package com.neilturner.aerialviews.ui.overlays

import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.widget.TextView

/**
 * [frame-patch] Google-style two-layer text shadow. Android text supports one shadow, so text is
 * drawn in two passes:
 *  1. soft ambient glow only: text + soft shadow is drawn into a temporary layer, then the letter
 *     shapes are erased from it (DST_OUT), leaving just the glow (so the fill is never doubled
 *     and letters don't get bolder);
 *  2. the text itself with a tight edge shadow, which gives faint "outline" definition on bright
 *     backgrounds without looking like subtitles.
 * Paint shadows are set directly (not via setShadowLayer) so drawing never triggers a redraw.
 */
object DualShadow {
    // Values in px (frame panel is 1.5x density)
    private const val SOFT_RADIUS = 18f
    private const val SOFT_DY = 2f
    private const val SOFT_COLOR = 0x4D000000 // ~30% black
    private const val TIGHT_RADIUS = 3f
    private const val TIGHT_DY = 1f
    private const val TIGHT_COLOR = 0x73000000 // ~45% black

    private val erase = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)

    fun draw(
        view: TextView,
        canvas: Canvas,
        drawText: (Canvas) -> Unit,
    ) {
        val paint = view.paint

        // Pass 1: soft glow only
        // Layer only as big as the text box plus room for the glow (clipping is off on the parents,
        // so an unbounded layer would be full-screen on every redraw).
        val pad = SOFT_RADIUS + SOFT_DY + 6f
        val bounds =
            android.graphics.RectF(
                -pad + view.scrollX,
                -pad + view.scrollY,
                view.width + pad + view.scrollX,
                view.height + pad + view.scrollY,
            )
        val layer = canvas.saveLayer(bounds, null)
        paint.setShadowLayer(SOFT_RADIUS, 0f, SOFT_DY, SOFT_COLOR)
        drawText(canvas)
        paint.clearShadowLayer()
        paint.xfermode = erase
        drawText(canvas)
        paint.xfermode = null
        canvas.restoreToCount(layer)

        // Pass 2: text with tight edge shadow
        paint.setShadowLayer(TIGHT_RADIUS, 0f, TIGHT_DY, TIGHT_COLOR)
        drawText(canvas)
    }
}
