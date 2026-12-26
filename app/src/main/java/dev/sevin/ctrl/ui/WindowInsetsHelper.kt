package dev.sevin.ctrl.ui

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

object WindowInsetsHelper {
    fun edgeToEdge(activity: AppCompatActivity, root: View, top: View? = null, bottom: View? = null) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val topPad = top?.let { intArrayOf(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom) }
        val bottomPad = bottom?.let { intArrayOf(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom) }
        val rootPad = intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            if (top != null && topPad != null) {
                top.setPadding(topPad[0], topPad[1] + bars.top, topPad[2], topPad[3])
            }
            val bottomInset = maxOf(bars.bottom, ime.bottom)
            if (bottom != null && bottomPad != null) {
                bottom.setPadding(bottomPad[0], bottomPad[1], bottomPad[2], bottomPad[3] + bottomInset)
                root.setPadding(rootPad[0] + bars.left, rootPad[1], rootPad[2] + bars.right, rootPad[3])
            } else {
                root.setPadding(rootPad[0] + bars.left, rootPad[1], rootPad[2] + bars.right, rootPad[3] + bottomInset)
            }
            insets
        }
        root.requestApplyInsets()
    }
}
