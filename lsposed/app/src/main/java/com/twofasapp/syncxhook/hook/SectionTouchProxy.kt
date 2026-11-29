package com.twofasapp.syncxhook.hook

import android.app.Activity
import android.util.Log
import android.view.MotionEvent
import android.view.View

// 叠加在官方页面上的区块拿不到触摸事件（事件被下层 Compose 消费），
// 因此在 Activity 分发触摸前做一次代理：命中区块矩形就转交给区块自己处理。
object SectionTouchProxy {

    private const val Tag = "SyncxHook"

    @Volatile
    var section: View? = null

    @Volatile
    private var intercepting = false

    fun onTouch(activity: Activity, event: MotionEvent): Boolean {
        val view = section ?: return false
        if (view.parent == null || !view.isAttachedToWindow) {
            intercepting = false
            return false
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            val x = event.rawX - location[0]
            val y = event.rawY - location[1]
            intercepting = x >= 0f && y >= 0f && x < view.width && y < view.height
            if (!intercepting) {
                return false
            }
            Log.i(Tag, "section touch intercepted at x=$x y=$y")
        }

        if (!intercepting) {
            return false
        }

        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX - location[0], event.rawY - location[1])
        view.dispatchTouchEvent(copy)
        copy.recycle()

        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            intercepting = false
        }
        return true
    }
}
