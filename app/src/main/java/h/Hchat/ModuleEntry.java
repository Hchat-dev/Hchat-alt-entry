package h.Hchat;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;

import h.Hchat.crash.CrashReportRuntime;
import h.Hchat.dexkit.DexFinder;
import h.Hchat.hooks.api.media.WeChatImageApi;
import h.Hchat.hooks.core.FeatureRegistry;
import h.Hchat.hooks.core.FeatureContext;
import h.Hchat.hooks.core.DexInstallScheduler;
import h.Hchat.hooks.core.FeatureManager;
import h.Hchat.hooks.core.HookMonitor;
import h.Hchat.hooks.core.HookRegistry;
import h.Hchat.hooks.core.MainHotReload;
import h.Hchat.hooks.core.ReloadReport;
import h.Hchat.reload.ReloadFeedback;
import h.Hchat.hooks.items.fakelocation.FakeLocationFeature;
import h.Hchat.hooks.items.custombottombar.CustomBottomBarFeature;
import h.Hchat.hooks.items.conversationtabs.ConversationTabsFeature;
import h.Hchat.hooks.items.hotupdate.DisableHotUpdateFeature;
import h.Hchat.hooks.items.miniprogrambaselib.FakeMiniProgramBaseLibFeature;
import h.Hchat.hooks.items.miniprogramsplashad.SkipGlobalMiniProgramSplashAdsFeature;
import h.Hchat.hooks.items.miniprogramvideoad.SkipMiniProgramVideoAdsFeature;
import h.Hchat.hooks.items.floatingshortcut.FloatingShortcutRuntime;
import h.Hchat.hooks.items.script.ScriptPluginRuntime;
import h.Hchat.hooks.items.script.agent.CodexWebGuard;
import h.Hchat.hooks.items.script.agent.ModuleResourceMenuFallback;
import h.Hchat.hooks.items.script.agent.ScriptPluginAgentLocalReverseTools;
import h.Hchat.hooks.items.tablet.WeChatTabletFeature;
import h.Hchat.loader.utils.NativeLibraryLoader;
import h.Hchat.preferences.ConfigStore;
import h.Hchat.preferences.HchatStorage;
import h.Hchat.preferences.ReloadPolicy;
import h.Hchat.preferences.TermsGate;
import h.Hchat.dexkit.DexBridgeHolder;
import h.Hchat.event.EventBus;
import h.Hchat.ui.UIRegistry;
import h.Hchat.utils.HLog;
import h.Hchat.utils.KavaReflector;

import org.luckypray.dexkit.DexKitBridge;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 模块入口。
 *
 * 启动流程：
 * 1. onPackageReady → 过滤目标包 + 目标进程
 * 2. 小程序子进程安装必要的缓存 Hook 和显式声明的小程序脚本插件
 * 3. 主进程在 Tinker attach 后优先安装自定义底栏 Hook
 * 4. Application.onCreate 后异步初始化完整模块
 *
 * 进程过滤：普通功能只在微信主进程加载；:appbrand* 使用独立的轻量运行时。
 */
public class ModuleEntry extends XposedModule {
    private static final String TAG = "[Hchat:Entry]";
    private static final String WECHAT_PKG = "com.tencent.mm";
    private static final Object DEXKIT_CREATE_LOCK = new Object();
    private static final Map<String, DexKitBridge> DEXKIT_BRIDGES = new ConcurrentHashMap<>();

    // 全局基础设施实例（模块生命周期内单例）
    private final EventBus eventBus = EventBus.get();
    private final UIRegistry uiRegistry = UIRegistry.get();

    private String processName;
    private volatile String reloadApkPath;
    private volatile ClassLoader reloadClassLoader;
    private java.lang.ref.WeakReference<?> previousLoader;
    private String previousObservation;
    private volatile Application reloadApplication;
    private volatile FeatureManager featureManager;
    private volatile FeatureContext featureContext;
    private SharedPreferences remotePolicyPrefs;
    private final SharedPreferences.OnSharedPreferenceChangeListener remotePolicyListener = (prefs, key) -> {
        if (key == null || ReloadPolicy.SAMPLING.equals(key)) {
            HookMonitor.Companion.setSampling(prefs.getBoolean(ReloadPolicy.SAMPLING, false));
        }
    };

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        bindModule(param);
    }

    private void bindModule(ModuleLoadedParam param) {
        processName = param.getProcessName();
        HLog.bind(this);
        NativeLibraryLoader.bindModuleApk(getModuleApplicationInfo().sourceDir);
        HookRegistry.get().bind(this);
        bindRemotePolicy();
    }

    private void bindRemotePolicy() {
        try {
            if ((getFrameworkProperties() & XposedInterface.PROP_CAP_REMOTE) == 0) return;
            SharedPreferences prefs = getRemotePreferences(ReloadPolicy.GROUP);
            HookMonitor.Companion.setSampling(prefs.getBoolean(ReloadPolicy.SAMPLING, false));
            prefs.registerOnSharedPreferenceChangeListener(remotePolicyListener);
            remotePolicyPrefs = prefs;
        } catch (Throwable ignored) {
        }
    }

    private void unbindRemotePolicy() {
        SharedPreferences prefs = remotePolicyPrefs;
        remotePolicyPrefs = null;
        if (prefs != null) {
            try {
                prefs.unregisterOnSharedPreferenceChangeListener(remotePolicyListener);
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean prepareHotReload() {
        if (!HchatStorage.INSTANCE.enableHotReload()) {
            HLog.e(TAG + " 配置存储不能独立释放，已禁用热重载: " + processName);
            return false;
        }
        HookRegistry.get().enableHotReload();
        return true;
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        Application app = reloadApplication;
        if (app == null) {
            if (processName != null && (processName.equals(WECHAT_PKG) || processName.contains(":appbrand"))) {
                HLog.i(TAG + " 当前进程尚未初始化完成，请稍后重试或重启: " + processName);
                reportRejection(param, "进程尚未初始化完成，请稍后重试");
            }
            return false;
        }
        boolean main = app.getPackageName().equals(processName);
        try {
            String reason = HookRegistry.get().retireForHotReload(() -> {
                if (main) {
                    FeatureManager manager = featureManager;
                    FeatureContext context = featureContext;
                    featureManager = null;
                    featureContext = null;
                    if (manager != null && context != null) {
                        manager.destroyForHotReload(context);
                    }
                    try {
                        FloatingShortcutRuntime.INSTANCE.destroy();
                    } catch (Throwable ignored) {
                    }
                    try {
                        CrashReportRuntime.uninstallForHotReload(app);
                    } catch (Throwable ignored) {
                    }
                    closeDexKitBridges();
                    eventBus.clearAll();
                    uiRegistry.clear();
                }
                String observation = previousLoader == null ? null : previousLoader.get() == null
                        ? "上次切换的旧类加载器已回收" : "上次切换的旧类加载器尚未回收，不能据此判断泄漏";
                String apkPath = reloadApkPath != null ? reloadApkPath : app.getApplicationInfo().sourceDir;
                try {
                    param.setSavedInstanceState(new Object[]{
                            app,
                            apkPath,
                            reloadClassLoader != null ? reloadClassLoader : app.getClassLoader(),
                            new java.lang.ref.WeakReference<>(getClass().getClassLoader()),
                            observation
                    });
                } catch (IllegalArgumentException unsupported) {
                    param.setSavedInstanceState(app);
                }
                return HchatStorage.INSTANCE.closeForHotReload();
            }, true);
            if (reason == null) {
                unbindRemotePolicy();
                return true;
            }
            HLog.e(TAG + " 拒绝热重载: " + processName + "，" + reason);
            reportRejection(param, reason);
        } catch (Throwable error) {
            HLog.e(TAG + " 热重载准备失败: " + processName, error);
            reportRejection(param, "清理旧状态或存储关闭失败，请重启");
        }
        return false;
    }

    private void reportRejection(HotReloadingParam param, String reason) {
        try {
            ReloadFeedback.send(param.getExtras(), "未切换：" + reason);
        } catch (Throwable error) {
            HLog.e(TAG + " 拒绝原因回传不可用", error);
        }
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        ReloadReport report = new ReloadReport();
        boolean restored;
        try {
            restored = HookRegistry.get().restoreHooks(param.getOldHookHandles(), () -> {
                bindModule(param);
                if (!prepareHotReload()) throw new IllegalStateException("热重载存储初始化失败: " + processName);
            }, () -> restoreProcess(param, report));
        } catch (RuntimeException | Error error) {
            reportResult(param, "接管失败，请重启进程。失败类型：" + error.getClass().getSimpleName());
            throw error;
        }
        boolean main = reloadApplication != null && reloadApplication.getPackageName().equals(processName);
        String summary = main
                ? "全量热重载完成 · 功能 " + (featureManager != null ? featureManager.installedFeatures().size() : 0) + " 项 · Hook " + HookRegistry.get().size()
                : report.summary() + " · Hook " + HookRegistry.get().size();
        if (previousObservation != null) summary += "\n" + previousObservation;
        reportResult(param, summary);
        String label = main ? "主进程" : "小程序";
        if (restored) {
            HLog.i(TAG + " " + label + "热重载完成: " + processName + "，Hook 数量: " + HookRegistry.get().size());
        } else {
            HLog.e(TAG + " " + label + "热重载后部分功能未恢复，请重启进程: " + processName);
        }
    }

    private void reportResult(HotReloadedParam param, String summary) {
        try {
            ReloadFeedback.send(param.getExtras(), summary);
        } catch (Throwable error) {
            HLog.e(TAG + " 重载结果回传不可用", error);
        }
        if (reloadApplication != null) {
            ReloadFeedback.save(reloadApplication, reloadApplication.getPackageName().equals(processName), summary);
        }
    }

    private boolean restoreProcess(HotReloadedParam param, ReloadReport report) {
        Object state = param.getSavedInstanceState();
        String savedApkPath = null;
        ClassLoader savedClassLoader = null;
        if (state instanceof Object[] parts) {
            if (parts.length == 5 && parts[3] instanceof java.lang.ref.WeakReference<?> weak) {
                state = parts[0];
                savedApkPath = parts[1] instanceof String s ? s : null;
                savedClassLoader = parts[2] instanceof ClassLoader cl ? cl : null;
                previousLoader = weak;
                previousObservation = parts[4] instanceof String status ? status : null;
            } else if (parts.length == 3 && parts[1] instanceof java.lang.ref.WeakReference<?> weak) {
                state = parts[0];
                previousLoader = weak;
                previousObservation = parts[2] instanceof String status ? status : null;
            }
        }
        if (!(state instanceof Application app)
                || !isWeChatPackage(app.getPackageName())
                || !(app.getPackageName().equals(processName) || isAppBrandProcess(app.getPackageName()))
                || !Process.is64Bit() || app.getClassLoader() == null) {
            throw new IllegalStateException("热重载缺少有效的宿主，请重启进程: " + processName);
        }
        boolean main = app.getPackageName().equals(processName);
        ClassLoader hostClassLoader = savedClassLoader != null ? savedClassLoader : app.getClassLoader();
        String apkPath = savedApkPath != null ? savedApkPath : app.getApplicationInfo().sourceDir;
        reloadApkPath = apkPath;
        reloadClassLoader = hostClassLoader;
        if (!main) {
            return initializeReloadableProcess(app, hostClassLoader, false, report);
        }
        if (TermsGate.INSTANCE.isAccepted(app)) {
            CrashReportRuntime.install(app, ModuleEntry.this.getClass().getClassLoader());
            try {
                ConversationTabsFeature.installEarly(hostClassLoader);
            } catch (Throwable e) {
                HLog.e(TAG + " 标签分组热重载安装失败", e);
            }
            try {
                FloatingShortcutRuntime.INSTANCE.install(app);
            } catch (Throwable e) {
                HLog.e(TAG + " 悬浮快捷菜单热重载安装失败", e);
            }
        }
        installCustomBottomBarEarly(app, hostClassLoader);
        boolean ok = initModuleSync(app, apkPath, hostClassLoader, null);
        reloadApplication = app;
        return ok;
    }

    @Override
    public void onPackageReady(PackageReadyParam ready) {
        if (!ready.isFirstPackage()) return;
        if (!isWeChatPackage(ready.getPackageName())) {
            detach();
            return;
        }
        if (!Process.is64Bit()) {
            HLog.e(TAG + " 当前版本仅支持 ARM64 微信进程，跳过32位进程: " + processName);
            detach();
            return;
        }

        boolean main = isMainProcess(ready);
        boolean appBrand = isAppBrandProcess(ready.getPackageName());
        reloadApkPath = ready.getApplicationInfo().sourceDir;
        if (main || appBrand) prepareHotReload();

        installHotUpdateEarlyHook(ready);
        installTabletEarlyHook(ready);

        if (!main) {
            if (appBrand) {
                installAppBrandProcessHook(ready);
            }
            return;
        }

        installMarsCdnHook(ready);
        installCustomBottomBarEarlyHook(ready);

        HookRegistry.get().intercept(
                KavaReflector.findDeclaredMethod(Application.class, "onCreate"),
                "entry.main.app_create",
                chain -> {
                    Application app = (Application) chain.getThisObject();
                    boolean target = app != null && ready.getPackageName().equals(app.getPackageName());
                    if (target && TermsGate.INSTANCE.isAccepted(app)) {
                        CrashReportRuntime.prepare(app);
                    }
                    Object result = chain.proceed();
                    if (!target) return result;
                    ClassLoader hostClassLoader = resolveHostClassLoader(app, ready);
                    reloadClassLoader = hostClassLoader;
                    if (TermsGate.INSTANCE.isAccepted(app)) {
                        CrashReportRuntime.install(app, ModuleEntry.this.getClass().getClassLoader());
                        try {
                            ConversationTabsFeature.installEarly(hostClassLoader);
                        } catch (Throwable e) {
                            HLog.e(TAG + " 标签分组早期安装失败", e);
                        }
                        try {
                            FloatingShortcutRuntime.INSTANCE.install(app);
                        } catch (Throwable e) {
                            HLog.e(TAG + " 悬浮快捷菜单早期安装失败", e);
                        }
                    }
                    installCustomBottomBarEarly(app, hostClassLoader);
                    String apkPath = ready.getApplicationInfo().sourceDir;
                    new Thread(() -> {
                        initModuleSync(app, apkPath, hostClassLoader, ready);
                        reloadApplication = app;
                    }, "Hchat-Init").start();
                    return result;
                }
        );
    }

    // ============ 包名与进程判断 ============

    /**
     * 判断是否为目标微信包。
     * 支持 com.tencent.mm 以及以 com.tencent.mm 开头的分身包名。
     */
    private boolean isWeChatPackage(String packageName) {
        return packageName != null && packageName.startsWith(WECHAT_PKG);
    }

    /**
     * 判断是否为主进程。
     * 微信主进程的 processName 等于 packageName。
     */
    private boolean isMainProcess(PackageReadyParam ready) {
        String process = processName;
        return process == null || process.equals(ready.getPackageName());
    }

    private boolean isAppBrandProcess(String packageName) {
        String process = processName;
        return process != null && packageName != null && process.startsWith(packageName + ":appbrand");
    }

    private Method tinkerAttachMethod(PackageReadyParam ready) {
        Class<?> owner = KavaReflector.loadClass(
                "com.tencent.tinker.loader.app.TinkerApplication", ready.getClassLoader());
        return KavaReflector.findDeclaredMethod(owner, "onBaseContextAttached",
                Context.class, long.class, long.class);
    }

    private void installAppBrandProcessHook(PackageReadyParam ready) {
        try {
            HookRegistry.get().intercept(
                    tinkerAttachMethod(ready),
                    "entry.appbrand.tinker_attach",
                    chain -> {
                        Object result = chain.proceed();
                        Context context = (Context) chain.getArg(0);
                        ClassLoader loader = resolveTinkerClassLoader(chain.getThisObject());
                        if (loader == null) {
                            loader = resolveHostClassLoader(context, ready);
                        }
                        installAppBrandProcessHook(context, loader, false, new ReloadReport());
                        return result;
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 小程序进程早期入口安装失败: " + e.getMessage(), e);
        }
        try {
            HookRegistry.get().intercept(
                    KavaReflector.findDeclaredMethod(Application.class, "onCreate"),
                    "entry.appbrand.app_create",
                    chain -> {
                        Object result = chain.proceed();
                        Application app = (Application) chain.getThisObject();
                        if (app != null && ready.getPackageName().equals(app.getPackageName())) {
                            initializeReloadableProcess(app, resolveHostClassLoader(app, ready), false, new ReloadReport());
                        }
                        return result;
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 小程序进程兜底入口安装失败: " + e.getMessage(), e);
        }
    }

    private boolean initializeReloadableProcess(Application app, ClassLoader loader, boolean main, ReloadReport report) {
        boolean restored = main ? MainHotReload.install(app, loader, report) : installAppBrandProcessHook(app, loader, true, report);
        reloadClassLoader = loader;
        reloadApplication = app;
        return restored;
    }

    private boolean installAppBrandProcessHook(Context context,
                                              ClassLoader classLoader,
                                              boolean applicationReady, ReloadReport report) {
        if (!TermsGate.INSTANCE.isAccepted(context)) return true;
        report.attempt(FakeMiniProgramBaseLibFeature.ID, () -> FakeMiniProgramBaseLibFeature.isEnabled(context),
                () -> FakeMiniProgramBaseLibFeature.installAppBrandProcessHook(context, classLoader));
        report.attempt(SkipMiniProgramVideoAdsFeature.ID, () -> SkipMiniProgramVideoAdsFeature.isEnabled(context),
                () -> SkipMiniProgramVideoAdsFeature.install(context, classLoader));
        if (!report.attempt(SkipGlobalMiniProgramSplashAdsFeature.ID, () -> SkipGlobalMiniProgramSplashAdsFeature.isEnabled(context),
                () -> SkipGlobalMiniProgramSplashAdsFeature.installCached(context, classLoader))) {
            HookRegistry.get().preventHotReload("小程序开屏任务已调度");
            SkipGlobalMiniProgramSplashAdsFeature.scheduleAppBrandProcessHook(context, classLoader);
        }
        report.attempt(FakeLocationFeature.ID, () -> FakeLocationFeature.isEnabled(context),
                () -> FakeLocationFeature.installCached(context, classLoader));
        if (applicationReady) {
            ScriptPluginRuntime.installAppBrandProcess(
                    context,
                    classLoader,
                    processName
            );
        }
        if (!report.getComplete() && applicationReady) {
            HLog.e(TAG + " 小程序进程Hook安装失败: " + processName + "，" + report.summary());
        }
        return report.getComplete();
    }

    // ============ 模块初始化 ============

    private void installHotUpdateEarlyHook(PackageReadyParam ready) {
        try {
            HookRegistry.get().intercept(
                    tinkerAttachMethod(ready),
                    "entry.hot_update.tinker_attach",
                    chain -> {
                        installHotUpdateForAttach(ready, (Context) chain.getArg(0), chain.getThisObject(), "before");
                        try {
                            return chain.proceed();
                        } finally {
                            installHotUpdateForAttach(ready, (Context) chain.getArg(0), chain.getThisObject(), "after");
                        }
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 热更新早期入口安装失败: " + e.getMessage(), e);
        }
    }

    private void installHotUpdateForAttach(PackageReadyParam ready,
                                           Context context,
                                           Object tinkerApp,
                                           String stage) {
        try {
            if (!TermsGate.INSTANCE.isAccepted(context)) return;
            if (!DisableHotUpdateFeature.isEnabled(context)) return;
            if ("before".equals(stage)) {
                DisableHotUpdateFeature.installEarly(context, ready.getClassLoader());
                return;
            }
            new Thread(() -> {
                DexInstallScheduler.runDexKitTask(() -> {
                    try {
                        ClassLoader hostClassLoader = resolveTinkerClassLoader(tinkerApp);
                        if (hostClassLoader == null) {
                            hostClassLoader = resolveHostClassLoader(context, ready);
                        }
                        NativeLibraryLoader nativeLibraryLoader = new NativeLibraryLoader();
                        nativeLibraryLoader.loadDexKit(context, ModuleEntry.this.getClass().getClassLoader());
                        DexKitBridge dexKit = createDexKitBridge(hostClassLoader, ready.getApplicationInfo().sourceDir);
                        DisableHotUpdateFeature.install(context, hostClassLoader, dexKit);
                    } catch (Throwable e) {
                        HLog.e(TAG + " 热更新后置安装失败: " + e.getMessage(), e);
                    }
                });
            }, "Hchat-HotUpdateHook").start();
        } catch (SecurityException e) {
            throw e;
        } catch (Throwable e) {
            HLog.e(TAG + " 热更新早期Hook失败(" + stage + "): " + e.getMessage(), e);
        }
    }

    private void installTabletEarlyHook(PackageReadyParam ready) {
        try {
            HookRegistry.get().intercept(
                    tinkerAttachMethod(ready),
                    "entry.tablet.tinker_attach",
                    chain -> {
                        installTabletHookForAttach(ready, (Context) chain.getArg(0), chain.getThisObject(), "before");
                        try {
                            return chain.proceed();
                        } finally {
                            installTabletHookForAttach(ready, (Context) chain.getArg(0), chain.getThisObject(), "after");
                        }
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 平板模式早期入口安装失败: " + e.getMessage(), e);
        }
    }

    private void installMarsCdnHook(PackageReadyParam ready) {
        WeChatImageApi.installMarsCdnManagerHook(
                ready.getClassLoader(), message -> HLog.e("[Hchat:WechatApi] " + message));
    }

    private void installCustomBottomBarEarlyHook(PackageReadyParam ready) {
        try {
            HookRegistry.get().intercept(
                    tinkerAttachMethod(ready),
                    "entry.custom_bottom_bar.tinker_attach",
                    chain -> {
                        Object result = chain.proceed();
                        Context context = (Context) chain.getArg(0);
                        ClassLoader classLoader = resolveTinkerClassLoader(chain.getThisObject());
                        if (classLoader == null) {
                            classLoader = resolveHostClassLoader(context, ready);
                        }
                        installCustomBottomBarEarly(context, classLoader);
                        return result;
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 自定义底栏早期入口安装失败: " + e.getMessage(), e);
        }
    }

    private void installCustomBottomBarEarly(Context context, ClassLoader classLoader) {
        try {
            if (!TermsGate.INSTANCE.isAccepted(context)) return;
            CustomBottomBarFeature.installEarly(context, classLoader);
        } catch (Throwable e) {
            HLog.e(TAG + " 自定义底栏早期Hook失败: " + e.getMessage(), e);
        }
    }

    private void installTabletHookForAttach(PackageReadyParam ready,
                                            Context context,
                                            Object tinkerApp,
                                            String stage) {
        try {
            if (!TermsGate.INSTANCE.isAccepted(context)) return;
            if (!WeChatTabletFeature.isEnabled(context)) return;
            ClassLoader resolvedClassLoader = resolveTinkerClassLoader(tinkerApp);
            if (resolvedClassLoader == null) {
                resolvedClassLoader = resolveHostClassLoader(context, ready);
            }
            final ClassLoader hostClassLoader = resolvedClassLoader;
            if (WeChatTabletFeature.installCached(context, hostClassLoader)) return;
            DexInstallScheduler.runDexKitTask(() -> {
                if (WeChatTabletFeature.installCached(context, hostClassLoader)) return;
                if (!"after".equals(stage)) {
                    if (!DisableHotUpdateFeature.isEnabled(context)) return;
                    NativeLibraryLoader nativeLibraryLoader = new NativeLibraryLoader();
                    nativeLibraryLoader.loadDexKit(context, ModuleEntry.this.getClass().getClassLoader());
                    DexKitBridge dexKit = createDexKitBridge(ready.getClassLoader(), ready.getApplicationInfo().sourceDir);
                    WeChatTabletFeature.install(context, ready.getClassLoader(), dexKit);
                    return;
                }
                NativeLibraryLoader nativeLibraryLoader = new NativeLibraryLoader();
                nativeLibraryLoader.loadDexKit(context, ModuleEntry.this.getClass().getClassLoader());
                DexKitBridge dexKit = createDexKitBridge(hostClassLoader, ready.getApplicationInfo().sourceDir);
                WeChatTabletFeature.install(context, hostClassLoader, dexKit);
            });
        } catch (SecurityException e) {
            throw e;
        } catch (Throwable e) {
            HLog.e(TAG + " 平板模式早期Hook失败(" + stage + "): " + e.getMessage(), e);
        }
    }

    private ClassLoader resolveTinkerClassLoader(Object tinkerApplication) {
        try {
            Object value = KavaReflector.invokeMethod(tinkerApplication, "getClassLoader");
            return value instanceof ClassLoader ? (ClassLoader) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean initModuleSync(Context hostContext,
                                   String apkPath,
                                   ClassLoader hostClassLoader,
                                   PackageReadyParam ready) {
        try {
            NativeLibraryLoader nativeLibraryLoader = new NativeLibraryLoader();
            nativeLibraryLoader.loadDexKit(hostContext, getClass().getClassLoader());
            nativeLibraryLoader.loadSilkCodec(hostContext, getClass().getClassLoader());

            Context moduleContext = createModuleContext(hostContext);
            ConfigStore configStore = new ConfigStore(hostContext);

            ModuleResourceMenuFallback.INSTANCE.install(hostClassLoader);

            DexInstallScheduler.runDexKitTask(() -> {
                DexKitBridge dexKit = createDexKitBridge(hostClassLoader, apkPath);
                DexFinder finder = new DexFinder(dexKit, hostClassLoader, hostContext);
                WeChatImageApi.installMarsCdnManagerHook(
                        finder.marsCdnManagerClass,
                        message -> HLog.e("[Hchat:WechatApi] " + message));

                DexBridgeHolder dexBridgeHolder = new DexBridgeHolder(
                        dexKit, finder, hostClassLoader, apkPath);
                ScriptPluginAgentLocalReverseTools.install(dexBridgeHolder, hostContext);

                featureContext = new FeatureContext(
                        hostContext,
                        moduleContext != null ? moduleContext : hostContext,
                        hostClassLoader,
                        ready,
                        dexKit,
                        finder,
                        eventBus,
                        configStore,
                        dexBridgeHolder,
                        uiRegistry
                );

                featureManager = FeatureRegistry.createDefaultManager();
                featureManager.installAll(featureContext);

                CodexWebGuard.INSTANCE.restore(hostContext);

                installMsgDescTextFallback(finder);
            });
            return true;
        } catch (Throwable e) {
            HLog.e(TAG + " 初始化失败: " + e, e);
            return false;
        }
    }

    /**
     * 防崩兜底：微信 8.0.76 的 pt0.r.l(Context, boolean) 存在未初始化局部变量，
     * 收到特殊小程序电商卡片消息（type 44 + ecsInfo）时 String.isEmpty() 对 null 调用导致崩溃。
     * 仅在消息描述调用抛出空指针异常时兜底返回空串。
     */
    private void installMsgDescTextFallback(DexFinder finder) {
        try {
            finder.resolveMsgDescTextApi();
            if (finder.msgDescTextMethods.isEmpty()) {
                HLog.e("[Hchat:WechatApi] 消息描述防崩兜底未定位到方法");
                return;
            }
            for (Method method : finder.msgDescTextMethods) {
                if (method == null) continue;
                try {
                    HookRegistry.get().intercept(
                            method,
                            "entry.msg_desc_fallback." + method.getDeclaringClass().getSimpleName() + "." + method.getName(),
                            chain -> {
                                try {
                                    return chain.proceed();
                                } catch (NullPointerException ignored) {
                                    return "";
                                }
                            }
                    );
                } catch (Throwable e) {
                    HLog.e("[Hchat:WechatApi] 消息描述防崩兜底安装失败: " + method, e);
                }
            }
        } catch (Throwable e) {
            HLog.e(TAG + " 消息描述防崩兜底安装失败: " + e.getMessage(), e);
        }
    }

    /**
     * 创建模块自身的 Context。
     * 通过 createPackageContext 获取模块自身的 Context，
     * 以便访问模块资源。
     */
    private Context createModuleContext(Context hostContext) {
        try {
            return hostContext.createPackageContext(
                    "h.Hchat",
                    Context.CONTEXT_IGNORE_SECURITY | Context.CONTEXT_INCLUDE_CODE
            );
        } catch (Throwable e) {
            return null;
        }
    }

    private ClassLoader resolveHostClassLoader(Context hostContext,
                                               PackageReadyParam ready) {
        ClassLoader lpClassLoader = ready.getClassLoader();
        ClassLoader contextClassLoader = null;
        ClassLoader threadClassLoader = null;
        try {
            contextClassLoader = hostContext.getClassLoader();
        } catch (Throwable ignored) {}
        try {
            threadClassLoader = Thread.currentThread().getContextClassLoader();
        } catch (Throwable ignored) {}

        if (isTinkerClassLoader(contextClassLoader)) return contextClassLoader;
        if (isTinkerClassLoader(threadClassLoader)) return threadClassLoader;
        if (contextClassLoader != null) return contextClassLoader;
        if (threadClassLoader != null) return threadClassLoader;
        return lpClassLoader;
    }

    private DexKitBridge createDexKitBridge(ClassLoader classLoader, String apkPath) {
        synchronized (DEXKIT_CREATE_LOCK) {
            String key = apkPath != null ? apkPath : "";
            DexKitBridge cached = DEXKIT_BRIDGES.get(key);
            if (cached != null) return cached;
            DexKitBridge bridge = DexKitBridge.createManaged(apkPath, 30_000L);
            DEXKIT_BRIDGES.put(key, bridge);
            return bridge;
        }
    }

    private void closeDexKitBridges() {
        synchronized (DEXKIT_CREATE_LOCK) {
            for (DexKitBridge bridge : DEXKIT_BRIDGES.values()) {
                try {
                    bridge.close();
                } catch (Throwable ignored) {
                }
            }
            DEXKIT_BRIDGES.clear();
        }
    }

    private boolean isTinkerClassLoader(ClassLoader classLoader) {
        if (classLoader == null) return false;
        String text = String.valueOf(classLoader);
        return text.contains("/tinker/") || text.contains("DelegateLastClassLoader");
    }
}
