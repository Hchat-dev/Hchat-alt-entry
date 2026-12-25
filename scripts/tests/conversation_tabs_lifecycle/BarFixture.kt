package h.Hchat.hooks.items.conversationtabs

import android.content.Context
import android.view.View

internal class Dp(val value: Float)
internal val Int.dp get() = Dp(toFloat())
internal class MutableState<Value>(var value: Value)
internal fun <Value> mutableStateOf(value: Value) = MutableState(value)
internal data class ConversationTabsBarState(val backdropSource: View? = null, val pageBgColor: Int = 0)

internal enum class ViewCompositionStrategy { DisposeOnDetachedFromWindow }
internal class ComposeView(context: Context) : View(context) {
    fun setViewCompositionStrategy(strategy: ViewCompositionStrategy) = Unit
}
internal class ChatEmbeddedComposeOwner {
    fun attach() = Unit
    fun install(view: View) = Unit
    fun installComposition(view: ComposeView) = Unit
    fun clear(view: View) = Unit
    fun destroy() = Unit
}
internal object ConversationTabsEmptyFooterGuard {
    fun install(classLoader: ClassLoader, isEnabled: () -> Boolean, findActionBar: (View) -> View?) = Unit
}
