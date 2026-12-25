package h.Hchat.hooks.api.ui;

import android.app.Activity;

import h.Hchat.hooks.core.HookRegistry;
import h.Hchat.utils.KavaReflector;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;


/**
 * 当前微信 Activity 跟踪 API。
 */
public final class WeChatCurrentActivityApi {
    public interface Logger {
        void log(String message);
    }

    private final Logger logger;
    private volatile WeakReference<Activity> currentActivity =
            new WeakReference<>(null);
    private volatile boolean installed;

    public WeChatCurrentActivityApi(Logger logger) {
        this.logger = logger;
    }

    public boolean isAvailable() {
        return installed;
    }

    public synchronized void install() {
        if (installed) return;
        try {
            Method onResume = KavaReflector.findDeclaredMethod(Activity.class, "onResume");
            Method onPause = KavaReflector.findDeclaredMethod(Activity.class, "onPause");
            Method onDestroy = KavaReflector.findDeclaredMethod(Activity.class, "onDestroy");
            HookRegistry.get().intercept(onResume, "wechat.current_activity.resume", chain -> {
                Object result = null;
                Throwable proceedError = null;
                try {
                    result = chain.proceed();
                } catch (Throwable error) {
                    proceedError = error;
                }
                try {
                    if (chain.getThisObject() instanceof Activity) {
                        currentActivity = new WeakReference<>((Activity) chain.getThisObject());
                    }
                } catch (Throwable ignored) {
                }
                if (proceedError != null) throw proceedError;
                return result;
            });
            HookRegistry.get().intercept(onPause, "wechat.current_activity.pause", chain -> {
                try {
                    return chain.proceed();
                } finally {
                    clearIfCurrent(chain.getThisObject());
                }
            });
            HookRegistry.get().intercept(onDestroy, "wechat.current_activity.destroy", chain -> {
                try {
                    return chain.proceed();
                } finally {
                    clearIfCurrent(chain.getThisObject());
                }
            });
            installed = true;
            log("当前Activity Hook已安装");
        } catch (Throwable e) {
            log("当前Activity Hook失败: " + e.getMessage());
        }
    }

    private void clearIfCurrent(Object object) {
        Activity current = currentActivity();
        if (current != null && current == object) currentActivity = new WeakReference<>(null);
    }

    public Activity currentActivity() {
        WeakReference<Activity> ref = currentActivity;
        return ref != null ? ref.get() : null;
    }

    public void updateCurrentActivity(Activity activity) {
        if (activity != null && !activity.isFinishing()) {
            currentActivity = new WeakReference<>(activity);
        }
    }

    public String currentActivityName() {
        Activity activity = currentActivity();
        return activity != null ? activity.getClass().getName() : "";
    }

    public boolean isCurrentActivity(String className) {
        String currentName = currentActivityName();
        return className != null && className.equals(currentName);
    }

    public boolean isCurrentActivityContains(String classNamePart) {
        String currentName = currentActivityName();
        return classNamePart != null && currentName.contains(classNamePart);
    }

    public boolean isInChatting() {
        return isCurrentActivityContains(".ui.chatting.");
    }

    private void log(String message) {
        if (logger != null) logger.log("[WeChatCurrentActivityApi] " + message);
    }
}
