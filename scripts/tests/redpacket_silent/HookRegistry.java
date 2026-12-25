package h.Hchat.hooks.core;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

public final class HookRegistry {
    private static final HookRegistry INSTANCE = new HookRegistry();
    private final Map<Method, List<MethodHook>> hooks = new HashMap<>();
    public static HookRegistry get() { return INSTANCE; }
    public void clear() { hooks.clear(); }
    public void hook(Method method, MethodHook hook) {
        hooks.computeIfAbsent(method, ignored -> new ArrayList<>()).add(hook);
    }
    public void fire(Object request, int error, String message, Object json) throws Throwable {
        Method method = request.getClass().getMethod("onGYNetEnd", int.class, String.class, JSONObject.class);
        List<MethodHook> callbacks = hooks.get(method);
        if (callbacks == null) throw new AssertionError("Callback was not hooked: " + method);
        MethodHook.MethodHookParam param = new MethodHook.MethodHookParam();
        param.thisObject = request;
        param.args = new Object[]{error, message, json};
        for (MethodHook callback : callbacks) callback.beforeHookedMethod(param);
        method.invoke(request, param.args);
        for (int index = callbacks.size() - 1; index >= 0; index--) callbacks.get(index).afterHookedMethod(param);
    }
}
