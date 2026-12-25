package h.Hchat.utils

object KavaReflector {
    fun declaredMethods(type: Class<*>) = type.declaredMethods.toList()
    fun declaredConstructors(type: Class<*>) = type.declaredConstructors.toList()
}
