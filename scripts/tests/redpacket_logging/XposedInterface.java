package io.github.libxposed.api;

public interface XposedInterface {
    void log(int priority, String tag, String message, Throwable throwable);
}
