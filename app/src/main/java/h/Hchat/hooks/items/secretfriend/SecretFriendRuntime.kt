package h.Hchat.hooks.items.secretfriend

import android.content.Context
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.items.conversationgroup.ConversationGroupHomeProjection
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap

/** 密友功能运行时：宿主上下文、首页刷新等跨模块入口。 */
object SecretFriendRuntime {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        SecretFriendPrefs.init(app)
    }

    fun context(): Context? = appContext

    fun count(): Int = SecretFriendState.hidden().size

    /**
     * 名单变化后刷新首页：优先刷新 Hchat 自己的投影，再尝试调用原生会话存储的
     * (int eventType, storage, Object) 通知方法。失败只记录，不影响配置落盘。
     */
    fun refreshHome(classLoader: ClassLoader?) {
        runCatching { ConversationGroupHomeProjection.refresh() }
            .onFailure { SecretFriendLog.w("sf: 刷新分组投影失败 ${it.message}") }
        runCatching { notifyNativeConversationStorage() }
            .onFailure { SecretFriendLog.w("sf: 通知原生会话存储失败 ${it.message}") }
    }

    private fun notifyNativeConversationStorage() {
        val database = WeChatApis.database() ?: return
        val root = database.getCoreStorage() ?: return
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Any>()
        queue.add(root)
        var visitedCount = 0
        while (queue.isNotEmpty() && visitedCount++ < 800) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            val type = current.javaClass
            if (type.name.startsWith("com.tencent.mm.storage.")) {
                val notify = findNotifyMethod(type, current)
                if (notify != null) {
                    KavaReflector.invoke(notify, current, 5, current, "")
                    return
                }
            }
            var cls: Class<*>? = type
            while (cls != null && cls != Any::class.java) {
                for (field in KavaReflector.declaredFields(cls)) {
                    if (KavaReflector.isStatic(field)) continue
                    val fieldType = field.type
                    if (fieldType == null || fieldType.isPrimitive || fieldType == String::class.java) continue
                    val value = KavaReflector.readField(field, current) ?: continue
                    if (value !is Any) continue
                    if (!visited.contains(value) && !value.javaClass.name.startsWith("android.")) {
                        queue.addLast(value)
                    }
                }
                cls = cls.superclass
            }
        }
    }

    private fun findNotifyMethod(type: Class<*>, receiver: Any): Method? {
        var cls: Class<*>? = type
        while (cls != null && cls != Any::class.java) {
            for (method in KavaReflector.declaredMethods(cls)) {
                if (Modifier.isStatic(method.modifiers) || method.name != "b") continue
                val params = method.parameterTypes
                if (params.size != 3 || method.returnType != Void.TYPE) continue
                if (params[0] != Int::class.javaPrimitiveType) continue
                if (!params[1].isAssignableFrom(receiver.javaClass)) continue
                if (params[2] != Any::class.java) continue
                return method
            }
            cls = cls.superclass
        }
        return null
    }
}
