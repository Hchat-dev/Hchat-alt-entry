package h.Hchat.utils

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup

/**
 * Remove a module-owned child outside the current ViewGroup detach dispatch.
 *
 * Removing a child synchronously from onDetachedFromWindow is unsafe on newer
 * Android versions: the parent may still be iterating its children while the
 * array is compacted, leaving a null slot visited by dispatchDetachedFromWindow.
 */
internal fun removeViewAfterDetach(view: View) {
    if (view.parent !is ViewGroup) return
    Handler(Looper.getMainLooper()).post {
        (view.parent as? ViewGroup)?.removeView(view)
    }
}
