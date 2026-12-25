package io.github.libxposed.api;

import java.lang.reflect.Executable;
import java.util.List;

public interface XposedInterface {
    int PRIORITY_DEFAULT = 50;
    int PRIORITY_HIGHEST = Integer.MAX_VALUE;
    int PRIORITY_LOWEST = Integer.MIN_VALUE;
    enum ExceptionMode { PASSTHROUGH, PROTECTIVE }

    interface Chain {
        Executable getExecutable();
        Object getThisObject();
        List<Object> getArgs();
        default Object getArg(int index) { return getArgs().get(index); }
        Object proceed() throws Throwable;
        Object proceed(Object[] args) throws Throwable;
        default Object proceedWith(Object receiver) throws Throwable { return proceed(); }
        default Object proceedWith(Object receiver, Object[] args) throws Throwable { return proceed(args); }
    }

    interface Hooker {
        Object intercept(Chain chain) throws Throwable;
    }

    interface HookHandle {
        String getId();
        Executable getExecutable();
        HookHandle replaceHook(Hooker hooker);
        void unhook();
    }

    interface HookBuilder {
        HookBuilder setId(String id);
        HookBuilder setPriority(int priority);
        HookBuilder setExceptionMode(ExceptionMode mode);
        HookHandle intercept(Hooker hooker);
    }

    HookBuilder hook(Executable method);
    void log(int priority, String tag, String message, Throwable error);
}
