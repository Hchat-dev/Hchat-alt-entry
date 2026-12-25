package h.Hchat.hooks.core;

import java.lang.reflect.Executable;
import java.util.HashMap;
import java.util.Map;

import h.Hchat.utils.HLog;
import io.github.libxposed.api.XposedInterface;

public abstract class MethodHook implements XposedInterface.Hooker {
    private final int priority;

    protected MethodHook() {
        this(XposedInterface.PRIORITY_DEFAULT);
    }

    protected MethodHook(int priority) {
        this.priority = priority;
    }

    public final int getPriority() {
        return priority;
    }

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {}

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {}

    @Override
    public final Object intercept(XposedInterface.Chain chain) throws Throwable {
        return invoke(chain, null);
    }

    final Object invoke(XposedInterface.Chain chain, Runnable onError) throws Throwable {
        MethodHookParam param = new MethodHookParam(chain);
        try {
            beforeHookedMethod(param);
        } catch (Throwable error) {
            if (onError != null) onError.run();
            HLog.e("[Hchat:Hook] before 回调失败: " + param.method, error);
            param.returnEarly = false;
        }
        if (!param.returnEarly) {
            try {
                param.setResult(chain.proceed(param.args));
            } catch (Throwable error) {
                param.setThrowable(error);
            }
        }
        Object result = param.result;
        Throwable throwable = param.throwable;
        try {
            afterHookedMethod(param);
        } catch (Throwable error) {
            if (onError != null) onError.run();
            HLog.e("[Hchat:Hook] after 回调失败: " + param.method, error);
            param.result = result;
            param.throwable = throwable;
        }
        if (param.throwable != null) throw param.throwable;
        return param.result;
    }

    public static final class MethodHookParam {
        public final Executable method;
        public final Object thisObject;
        public final Object[] args;
        private Map<String, Object> extras;
        private boolean returnEarly;
        private Object result;
        private Throwable throwable;

        private MethodHookParam(XposedInterface.Chain chain) {
            method = chain.getExecutable();
            thisObject = chain.getThisObject();
            args = chain.getArgs().toArray();
        }

        public Object getResult() {
            return result;
        }

        public void setResult(Object value) {
            result = value;
            throwable = null;
            returnEarly = true;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }

        public void setThrowable(Throwable error) {
            result = null;
            throwable = error;
            returnEarly = true;
        }

        public void setObjectExtra(String key, Object value) {
            if (extras == null) extras = new HashMap<>();
            extras.put(key, value);
        }

        public Object getObjectExtra(String key) {
            return extras == null ? null : extras.get(key);
        }
    }
}
