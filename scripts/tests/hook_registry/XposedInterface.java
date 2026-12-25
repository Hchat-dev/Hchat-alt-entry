package io.github.libxposed.api;

import java.lang.reflect.Executable;
import java.util.List;

public interface XposedInterface {
    int PRIORITY_DEFAULT = 50;
    int PRIORITY_HIGHEST = Integer.MAX_VALUE;
    enum ExceptionMode { PASSTHROUGH }

    interface Chain {
        Executable getExecutable();
        Object getThisObject();
        List<Object> getArgs();
        Object proceed() throws Throwable;
        Object proceed(Object... args) throws Throwable;
    }

    interface Hooker {
        Object intercept(Chain chain) throws Throwable;
    }

    interface HookHandle {
        void unhook();
    }

    interface HookBuilder {
        HookBuilder setPriority(int priority);
        HookBuilder setExceptionMode(ExceptionMode mode);
        HookHandle intercept(Hooker hooker);
    }

    HookBuilder hook(Executable method);
    void log(int priority, String tag, String message, Throwable error);
}
