package h.Hchat.hooks.items.payment.core;

import android.util.Log;
import h.Hchat.utils.HLog;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class LoggerRegression {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static void expectLog(List<Log.Entry> entries, int priority, String message, Throwable throwable) {
        check(entries.size() == 1, "日志必须且只能输出一次：" + message + "，实际：" + entries);
        Log.Entry entry = entries.remove(0);
        check(entry.priority() == priority, "日志等级不符：" + entry);
        check("Hchat".equals(entry.tag()), "日志标签不符：" + entry);
        check(message.equals(entry.message()), "日志原文必须完整保留：" + entry);
        check(entry.throwable() == throwable, "必须原样传递异常，无异常时必须为 null：" + entry);
    }

    public static void main(String[] arguments) throws Exception {
        Class<?> logger;
        try {
            logger = Class.forName("h.Hchat.hooks.items.payment.core.RedPacketLogger");
        } catch (ClassNotFoundException missing) {
            throw new AssertionError("缺少红包日志入口", missing);
        }
        Method log = logger.getMethod("log", Object.class);
        Method error = logger.getMethod("error", String.class, Throwable.class);
        IllegalArgumentException nested = new IllegalArgumentException("底层原因");
        IllegalStateException cause = new IllegalStateException("实际错误文本", nested);
        HLog.e("未绑定时的错误");
        expectLog(Log.entries, Log.ERROR, "未绑定时的错误", null);
        HLog.e("未绑定时的异常", cause);
        expectLog(Log.entries, Log.ERROR, "未绑定时的异常", cause);
        HLog.i("未绑定时的状态");
        expectLog(Log.entries, Log.INFO, "未绑定时的状态", null);

        List<Log.Entry> framework = new ArrayList<>();
        HLog.bind((priority, tag, message, throwable) ->
                framework.add(new Log.Entry(priority, tag, message, throwable)));
        HLog.i("已绑定时的状态");
        expectLog(framework, Log.INFO, "已绑定时的状态", null);
        for (String message : new String[] {"诊断启动：总开关=true 模式=1", "规则忽略：非白名单",
                "消息观察：累计=1", "hookAll 完成", "进入静默模式, sendid=test",
                "请求对象已创建", "收红包响应", "拆红包完成"}) {
            log.invoke(null, message);
            check(framework.isEmpty(), "正常流程不得输出调试或错误日志：" + message);
            check(Log.entries.isEmpty(), "正常流程不得输出 Android 日志：" + message);
        }
        for (String message : new String[] {"ERROR 原始错误", "安装失败: 原始原因", "未找到组件", "接口不可用", "无合适方法", "回调异常"}) {
            log.invoke(null, message);
            expectLog(framework, Log.ERROR, "[Hchat:RedPacket] " + message, null);
        }
        error.invoke(null, "缺失组件", null);
        expectLog(framework, Log.ERROR, "[Hchat:RedPacket] 缺失组件", null);
        error.invoke(null, "消息观察安装失败", cause);
        expectLog(framework, Log.ERROR, "[Hchat:RedPacket] 消息观察安装失败", cause);
        check(cause.getCause() == nested, "嵌套原因必须保留");
        log.invoke(null, cause);
        expectLog(framework, Log.ERROR, "[Hchat:RedPacket] 异常", cause);
        log.invoke(null, new Object[] {null});
        check(framework.isEmpty(), "空日志不得产生噪声");
        check(Log.entries.isEmpty(), "已绑定框架时不得重复写入 Android 日志");
        HLog.bind(null);
        HLog.e("解除绑定", cause);
        expectLog(Log.entries, Log.ERROR, "解除绑定", cause);
        check(framework.isEmpty(), "解除绑定后不能再使用旧框架");
        System.out.println("红包日志回归通过，断言=" + checks);
    }
}
