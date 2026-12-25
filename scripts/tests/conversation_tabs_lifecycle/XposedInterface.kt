package io.github.libxposed.api

interface XposedInterface {
    interface HookHandle {
        fun unhook()
    }
}
