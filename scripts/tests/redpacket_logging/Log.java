package android.util;

import java.util.ArrayList;
import java.util.List;

public final class Log {
    public static final int INFO = 4;
    public static final int ERROR = 6;
    public record Entry(int priority, String tag, String message, Throwable throwable) {}
    public static final List<Entry> entries = new ArrayList<>();

    public static int e(String tag, String message, Throwable throwable) {
        entries.add(new Entry(ERROR, tag, message, throwable));
        return 0;
    }

    public static int i(String tag, String message) {
        entries.add(new Entry(INFO, tag, message, null));
        return 0;
    }
}
