package h.Hchat;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Modern libxposed API 101 entry.
 *
 * <p>Keeping the target API at 101 allows this module to declare a static
 * LSPosed scope while still delegating the actual hook installation to the
 * existing legacy Xposed implementation in {@link ModuleEntry}.</p>
 */
public class ModernEntry extends XposedModule {
    private static final String TAG = "[Hchat:ModernEntry]";

    private final AtomicBoolean handled = new AtomicBoolean(false);
    private volatile String processName;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        if (param != null) {
            processName = param.getProcessName();
        }
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (param == null || !handled.compareAndSet(false, true)) return;
        try {
            Constructor<XC_LoadPackage.LoadPackageParam> constructor =
                    XC_LoadPackage.LoadPackageParam.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            XC_LoadPackage.LoadPackageParam loadParam = constructor.newInstance();
            loadParam.packageName = param.getPackageName();
            loadParam.processName = processName != null
                    ? processName : param.getPackageName();
            loadParam.classLoader = param.getClassLoader();
            loadParam.appInfo = param.getApplicationInfo();
            loadParam.isFirstApplication = param.isFirstPackage();
            new ModuleEntry().handleLoadPackage(loadParam);
        } catch (Throwable throwable) {
            handled.set(false);
            Log.e(TAG, "modern entry delegation failed", throwable);
        }
    }
}
