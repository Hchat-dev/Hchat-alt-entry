package io.github.libxposed.api;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.List;

public interface XposedInterface {
    int API_101 = 101;
    int API_102 = 102;
    long PROP_CAP_SYSTEM = 1L;
    long PROP_CAP_REMOTE = 2L;
    long PROP_RT_API_PROTECTION = 4L;
    int PRIORITY_DEFAULT = 50;
    int PRIORITY_HIGHEST = Integer.MAX_VALUE;
    int PRIORITY_LOWEST = Integer.MIN_VALUE;
    enum ExceptionMode { DEFAULT, PASSTHROUGH, PROTECTIVE }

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

    interface Invoker<T extends Invoker<T, U>, U extends Executable> {
        interface Type {
            final class Origin implements Type {}
            Origin ORIGIN = new Origin();
        }
        T setType(Type type);
        Object invoke(Object thisObject, Object... args) throws Throwable;
        Object invokeSpecial(Object thisObject, Object... args) throws Throwable;
    }

    interface CtorInvoker<T> extends Invoker<CtorInvoker<T>, Constructor<T>> {
        T newInstance(Object... args) throws Throwable;
        <U> U newInstanceSpecial(Class<U> subClass, Object... args) throws Throwable;
    }

    default int getApiVersion() { return API_102; }
    default String getFrameworkName() { return "StubLSPosed"; }
    default String getFrameworkVersion() { return "1.0"; }
    default long getFrameworkVersionCode() { return 102L; }
    default long getFrameworkProperties() { return PROP_CAP_REMOTE | PROP_RT_API_PROTECTION; }
    HookBuilder hook(Executable method);
    default HookBuilder hookClassInitializer(Class<?> origin) { throw new UnsupportedOperationException(); }
    default boolean deoptimize(Executable method) { return false; }
    default Invoker<?, Method> getInvoker(Method method) { throw new UnsupportedOperationException(); }
    default <T> CtorInvoker<T> getInvoker(Constructor<T> constructor) { throw new UnsupportedOperationException(); }
    void log(int priority, String tag, String message, Throwable error);
}
