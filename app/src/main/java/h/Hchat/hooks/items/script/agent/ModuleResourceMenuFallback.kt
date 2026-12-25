package h.Hchat.hooks.items.script.agent

import android.content.Context
import android.content.res.Resources
import h.Hchat.hooks.core.MethodHook
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.utils.KavaReflector
import h.Hchat.utils.HLog

object ModuleResourceMenuFallback {

    private const val MENU_BUILDER = "com.android.internal.view.menu.MenuBuilder"

    private val INT = Int::class.javaPrimitiveType!!

    private val selectionMenus = java.util.WeakHashMap<Any, Boolean>()

    private val LABELS = mapOf(
        "copy_text" to "复制",
        "paste_text" to "粘贴",
        "text_selection_more" to "更多",
        "select_all" to "全选",
    )

    private val LABELS_BY_ITEM = mapOf(1 to "复制", 2 to "粘贴", 3 to "更多")

    fun install(classLoader: ClassLoader) {
        hookTitleResourceOverload(classLoader, "add")
        hookTitleResourceOverload(classLoader, "addSubMenu")
        hookClickDispatch(classLoader)
    }

    private fun hookClickDispatch(classLoader: ClassLoader) {
        try {
            val menuBuilderClass = checkNotNull(KavaReflector.loadClass(MENU_BUILDER, classLoader))
            val dispatch = checkNotNull(KavaReflector.findDeclaredMethod(
                menuBuilderClass, "dispatchMenuItemSelected", menuBuilderClass, android.view.MenuItem::class.java
            ))
            HookRegistry.get().hook(dispatch,
                object : MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val item = param.args?.getOrNull(1) as? android.view.MenuItem ?: return
                        val menu = param.args?.getOrNull(0) ?: param.thisObject
                        if (!isSelectionMenu(menu) && !isSelectionMenu(param.thisObject)) return
                        val terminal = TerminalBridge.current() ?: return
                        when (item.itemId) {
                            1 -> {
                                val text = terminal.selectedText()
                                if (text.isNullOrEmpty()) return
                                terminal.copyToClipboard(text)
                                terminal.stopSelection()
                            }
                            2 -> {
                                terminal.stopSelection()
                                terminal.pasteFromClipboard()
                            }
                            3 -> {
                                terminal.stopSelection()
                                terminal.showMoreMenu()
                            }
                            else -> return
                        }
                        closeActionMode(menu)
                        param.result = true
                    }
                },
            )
        } catch (t: Throwable) {
            HLog.e("选词菜单点击接管安装失败", t)
        }
    }

    private fun closeActionMode(menu: Any?) {
        runCatching {
            val actionMode = KavaReflector.readField(menu, "mCallback") ?: return
            KavaReflector.invokeMethod(actionMode, "finish")
        }
    }

    private fun markSelectionMenu(menuBuilder: Any) {
        synchronized(selectionMenus) { selectionMenus[menuBuilder] = true }
    }

    private fun isSelectionMenu(menuBuilder: Any?): Boolean {
        if (menuBuilder == null) return false
        return synchronized(selectionMenus) { selectionMenus.containsKey(menuBuilder) }
    }

    private fun hookTitleResourceOverload(classLoader: ClassLoader, method: String) {
        try {
            val owner = checkNotNull(KavaReflector.loadClass(MENU_BUILDER, classLoader))
            val resourceMethod = checkNotNull(KavaReflector.findDeclaredMethod(owner, method, INT, INT, INT, INT))
            val textMethod = checkNotNull(KavaReflector.findDeclaredMethod(
                owner, method, INT, INT, INT, CharSequence::class.java
            ))
            HookRegistry.get().hook(resourceMethod,
                object : MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val args = param.args ?: return
                        if (args.size < 4) return
                        val resId = args[3] as? Int ?: return
                        if (resId == 0) return
                        val context = contextOf(param.thisObject) ?: return

                        val entry = ModuleResources.entryName(context, resId)
                        val hostRes = resourcesOf(param.thisObject)
                        val hostIsString = hostRes != null && runCatching {
                            hostRes.getResourceTypeName(resId)
                        }.getOrNull() == "string"

                        val termuxMenu = isTermuxSelectionMenu(param.thisObject)
                        val label: CharSequence? = when {
                            entry != null && LABELS.containsKey(entry) && (!hostIsString || termuxMenu) ->
                                LABELS[entry]
                            entry != null && !hostIsString && termuxMenu -> ModuleResources.text(context, resId)
                            entry == null && !hostIsString && termuxMenu ->
                                LABELS_BY_ITEM[args[1] as? Int ?: -1]
                            else -> null
                        }
                        if (label == null) return
                        if (termuxMenu) markSelectionMenu(param.thisObject)

                        val item = runCatching {
                            KavaReflector.invoke(
                                textMethod, param.thisObject,
                                args[0],
                                args[1],
                                args[2],
                                label,
                            )
                        }.getOrNull() ?: return
                        param.result = item
                    }
                },
            )
        } catch (t: Throwable) {
            HLog.e("菜单资源兜底安装失败: $method", t)
        }
    }

    private fun isTermuxSelectionMenu(menuBuilder: Any): Boolean =
        fromCallStack() || fromMenuCallback(menuBuilder)

    private fun fromCallStack(): Boolean = runCatching {
        Throwable().stackTrace.any { it.className.startsWith("com.termux.view") }
    }.getOrDefault(false)

    private fun fromMenuCallback(menuBuilder: Any): Boolean = runCatching {
        val actionMode = KavaReflector.readField(menuBuilder, "mCallback") ?: return false
        val callback = KavaReflector.readField(actionMode, "mCallback") ?: return false
        callback.javaClass.name.startsWith("com.termux.view")
    }.getOrDefault(false)

    private fun resourcesOf(menuBuilder: Any): Resources? =
        runCatching { KavaReflector.readField(menuBuilder, "mResources") as? Resources }
            .getOrNull()
            ?: runCatching { KavaReflector.invokeMethod(menuBuilder, "getResources") as? Resources }
                .getOrNull()

    private fun contextOf(menuBuilder: Any): Context? =
        runCatching { KavaReflector.invokeMethod(menuBuilder, "getContext") as? Context }.getOrNull()
}
