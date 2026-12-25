package h.Hchat.hooks.core;

public class MethodHook {
    public static final class MethodHookParam {
        public Object thisObject;
        public Object[] args;
    }
    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {}
    protected void afterHookedMethod(MethodHookParam param) throws Throwable {}
}
