package h.Hchat;

import android.app.Application;
import android.content.Context;
import android.os.Process;

import h.Hchat.crash.CrashReportRuntime;
import h.Hchat.dexkit.DexFinder;
import h.Hchat.hooks.api.media.WeChatImageApi;
import h.Hchat.hooks.core.FeatureRegistry;
import h.Hchat.hooks.core.FeatureContext;
import h.Hchat.hooks.core.DexInstallScheduler;
import h.Hchat.hooks.core.FeatureManager;
import h.Hchat.hooks.core.HookRegistry;
import h.Hchat.hooks.core.MainHotReload;
import h.Hchat.hooks.core.ReloadReport;
import h.Hchat.reload.ReloadFeedback;
import h.Hchat.hooks.core.MethodHook;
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
    private ClassLoader reloadClassLoader;
    private java.lang.ref.WeakReference<?> previousLoader;
    private String previousObservation;
    private volatile Application reloadApplication;
    private FeatureManager featureManager;
    private FeatureContext featureContext;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        bindModule(param);
    }

    private void bindModule(ModuleLoadedParam param) {
        processName = param.getProcessName();
        HLog.bind(this);
        NativeLibraryLoader.bindModuleApk(getModuleApplicationInfo().sourceDir);
        HookRegistry.get().bind(this);
    }

    private boolean prepareHotReload() {
        if (!HchatStorage.INSTANCE.enableHotReload()) {
            HLog.e(TAG + " 配置存储不能独立释放，已禁用热重载: " + processName);
            return false;
        }
        HookRegistry.get().enableHotReload();
        return true;
    }

    private boolean allowsRemoteReload(boolean main) {
        try {
            if ((getFrameworkProperties() & XposedInterface.PROP_CAP_REMOTE) == 0) return true;
            return getRemotePreferences(ReloadPolicy.GROUP).getBoolean(
                    main ? ReloadPolicy.MAIN : ReloadPolicy.APP_BRAND, true);
        } catch (UnsupportedOperationException ignored) {
            return true;
        } catch (RuntimeException error) {
            HLog.e(TAG + " 读取框架热重载配置失败", error);
            return false;
        }
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        Application app = reloadApplication;
        if (app == null) {
            HLog.i(TAG + " 当前进程未进入可热重载状态，请重启进程: " + processName);
            reportRejection(param, "未进入调试模式或进程尚未就绪，请重启进程");
            return false;
        }
        if (!allowsRemoteReload(app.getPackageName().equals(processName))) {
            HLog.i(TAG + " 框架配置未允许本次热重载: " + processName);
            reportRejection(param, "框架配置不允许本次重载，请检查权限");
            return false;
        }
        try {
            String reason = HookRegistry.get().retireForHotReload(() -> {
                if (app.getClassLoader() != reloadClassLoader) {
                    throw new IllegalStateException("宿主类加载器已变化，请重启进程: " + processName);
                }
                if (app.getPackageName().equals(processName) && !MainHotReload.canStart(app)) {
                    throw new IllegalStateException("主进程调试条件已变化，请重启微信");
                }
                String observation = previousLoader == null ? null : previousLoader.get() == null
                        ? "上次切换的旧类加载器已回收" : "上次切换的旧类加载器尚未回收，不能据此判断泄漏";
                try {
                    param.setSavedInstanceState(new Object[]{app,
                            new java.lang.ref.WeakReference<>(getClass().getClassLoader()), observation});
                } catch (IllegalArgumentException unsupported) {
                    param.setSavedInstanceState(app);
                }
                return HchatStorage.INSTANCE.closeForHotReload();
            });
            if (reason == null) return true;
            HLog.e(TAG + " 拒绝热重载: " + processName + "，" + reason);
            reportRejection(param, reason);
        } catch (Throwable error) {
            HLog.e(TAG + " 热重载准备失败: " + processName, error);
            reportRejection(param, "启动条件、类加载器或存储状态发生变化，请重启");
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
        String summary = report.summary() + " · Hook " + HookRegistry.get().size();
        if (previousObservation != null) summary += "\n" + previousObservation;
        reportResult(param, summary);
        String label = reloadApplication.getPackageName().equals(processName) ? "主进程" : "小程序";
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
        if (state instanceof Object[] parts && parts.length == 3 && parts[1] instanceof java.lang.ref.WeakReference<?> weak) {
            state = parts[0];
            previousLoader = weak;
            previousObservation = parts[2] instanceof String status ? status : null;
        }
        if (!(state instanceof Application app)
                || !isWeChatPackage(app.getPackageName())
                || !(app.getPackageName().equals(processName) || isAppBrandProcess(app.getPackageName()))
                || !Process.is64Bit() || app.getClassLoader() == null) {
            throw new IllegalStateException("热重载缺少有效的宿主，请重启进程: " + processName);
        }
        boolean main = app.getPackageName().equals(processName);
        if (main && !MainHotReload.canStart(app)) {
            throw new IllegalStateException("主进程调试条件已变化，请重启微信");
        }
        return initializeReloadableProcess(app, app.getClassLoader(), main, report);
    }

    @Override
    public void onPackageReady(PackageReadyParam ready) {
        // 1. 包名过滤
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

        boolean appBrand = isAppBrandProcess(ready.getPackageName());
        boolean mainTrial = ready.getPackageName().equals(processName)
                && MainHotReload.consume(ready.getApplicationInfo().dataDir)
                && allowsRemoteReload(true) && prepareHotReload();
        if (appBrand) prepareHotReload();

        // 热更新加载发生在 Tinker attach 阶段，必须早于普通功能初始化安装。
        installHotUpdateEarlyHook(ready);

        // 平板模式需要在微信所有进程保持一致，避免升级/降级后登录态校验看到不同设备形态。
        installTabletEarlyHook(ready);

        // 2. 子进程只安装明确需要的最小 Hook。
        if (!isMainProcess(ready)) {
            if (appBrand) {
                installAppBrandProcessHook(ready);
            }
            return;
        }

        // 3. Mars CDN 管理器可能早于模块 API 初始化创建，先按稳定类名捕获实例。
        if (!mainTrial) installMarsCdnHook(ready);

        // 底栏在 LauncherUI 首帧前创建，必须早于完整 DexKit 初始化安装 Hook。
        installCustomBottomBarEarlyHook(ready, mainTrial);

        // 4. Hook Application.onCreate，等 Application 完全初始化后再启动模块
        HookRegistry.get().hook(KavaReflector.findDeclaredMethod(Application.class, "onCreate"),
                new MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Application app = (Application) param.thisObject;
                        if (!ready.getPackageName().equals(app.getPackageName())) return;
                        if (mainTrial) {
                            if (HookRegistry.get().allowsHotReload() && MainHotReload.canStart(app)) {
                                param.setObjectExtra("mainTrial", true);
                                return;
                            }
                            HookRegistry.get().preventHotReload("已回到完整启动流程");
                            HLog.i(TAG + " 主进程调试条件已变化，本次启动加载完整功能");
                            installMarsCdnHook(ready);
                        }
                        if (TermsGate.INSTANCE.isAccepted(app)) {
                            CrashReportRuntime.prepare(app);
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Application app = (Application) param.thisObject;
                        if (param.hasThrowable() || !ready.getPackageName().equals(app.getPackageName())) return;
                        if (Boolean.TRUE.equals(param.getObjectExtra("mainTrial"))) {
                            initializeReloadableProcess(app, resolveHostClassLoader(app, ready), true, new ReloadReport());
                            return;
                        }
                        if (TermsGate.INSTANCE.isAccepted(app)) {
                            CrashReportRuntime.install(app, ModuleEntry.this.getClass().getClassLoader());
                            // 标签栏先捕获首页根视图，不能等待后台 DexKit 初始化后再挂载。
                            try {
                                ConversationTabsFeature.installEarly(resolveHostClassLoader(app, ready));
                            } catch (Throwable e) {
                                HLog.e(TAG + " 标签分组早期安装失败", e);
                            }
                            // 悬浮入口不依赖 DexKit，先注册生命周期，避免错过首个 Activity。
                            try {
                                FloatingShortcutRuntime.INSTANCE.install(app);
                            } catch (Throwable e) {
                                HLog.e(TAG + " 悬浮快捷菜单早期安装失败", e);
                            }
                        }
                        installCustomBottomBarEarly(app, resolveHostClassLoader(app, ready));
                        new Thread(() -> initModule(app, ready), "Hchat-Init").start();
                    }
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
            HookRegistry.get().hook(tinkerAttachMethod(ready),
                    new MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Context context = (Context) param.args[0];
                            ClassLoader loader = resolveTinkerClassLoader(param.thisObject);
                            if (loader == null) {
                                loader = resolveHostClassLoader(context, ready);
                            }
                            installAppBrandProcessHook(context, loader, false, new ReloadReport());
                        }
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 小程序进程早期入口安装失败: " + e.getMessage(), e);
        }
        try {
            HookRegistry.get().hook(KavaReflector.findDeclaredMethod(Application.class, "onCreate"),
                    new MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Application app = (Application) param.thisObject;
                            if (param.hasThrowable() || !ready.getPackageName().equals(app.getPackageName())) return;
                            initializeReloadableProcess(app, resolveHostClassLoader(app, ready), false, new ReloadReport());
                        }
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
            HookRegistry.get().hook(tinkerAttachMethod(ready),
                    new MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            installHotUpdateForAttach(ready, param, "before");
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            installHotUpdateForAttach(ready, param, "after");
                        }
                    }
            );
        } catch (Throwable e) {
            HLog.e(TAG + " 热更新早期入口安装失败: " + e.getMessage(), e);
        }
    }

    private void installHotUpdateForAttach(PackageReadyParam ready,
                                           MethodHook.MethodHookParam param,
                                           String stage) {
        try {
            Context context = (Context) param.args[0];
            if (!TermsGate.INSTANCE.isAccepted(context)) return;
            if (!DisableHotUpdateFeature.isEnabled(context)) return;
            HookRegistry.get().preventHotReload("已进入屏蔽热更新安装流程");
            if ("before".equals(stage)) {
                DisableHotUpdateFeature.installEarly(context, ready.getClassLoader());
                return;
            }
            new Thread(() -> {
                DexInstallScheduler.runDexKitTask(() -> {
                    try {
                        ClassLoader hostClassLoader = resolveTinkerClassLoader(param.thisObject);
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
            HookRegistry.get().hook(tinkerAttachMethod(ready),
                    new MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            installTabletHookForAttach(ready, param, "before");
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            installTabletHookForAttach(ready, param, "after");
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

    private void installCustomBottomBarEarlyHook(PackageReadyParam ready, boolean mainTrial) {
        try {
            HookRegistry.get().hook(tinkerAttachMethod(ready),
                    new MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Context context = (Context) param.args[0];
                            if (mainTrial) {
                                if (MainHotReload.canStart(context)) return;
                                HookRegistry.get().preventHotReload("已进入底栏早期安装流程");
                            }
                            ClassLoader classLoader = resolveTinkerClassLoader(param.thisObject);
                            if (classLoader == null) {
                                classLoader = resolveHostClassLoader(context, ready);
                            }
                            installCustomBottomBarEarly(context, classLoader);
                        }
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
                                            MethodHook.MethodHookParam param,
                                            String stage) {
        try {
            Context context = (Context) param.args[0];
            if (!TermsGate.INSTANCE.isAccepted(context)) return;
            if (!WeChatTabletFeature.isEnabled(context)) return;
            HookRegistry.get().preventHotReload("已进入平板模式早期安装流程");
            ClassLoader resolvedClassLoader = resolveTinkerClassLoader(param.thisObject);
            if (resolvedClassLoader == null) {
                resolvedClassLoader = resolveHostClassLoader(context, ready);
            }
            final ClassLoader hostClassLoader = resolvedClassLoader;
            // 缓存安装不使用 DexKit，避免主线程等待后台预热持有的串行门。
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

    private void initModule(Context hostContext, PackageReadyParam ready) {
        try {
            // 1. 加载 Native 库（DexKit）
            NativeLibraryLoader nativeLibraryLoader = new NativeLibraryLoader();
            nativeLibraryLoader.loadDexKit(hostContext, getClass().getClassLoader());
            nativeLibraryLoader.loadSilkCodec(hostContext, getClass().getClassLoader());

            // 2. 创建模块自身 Context
            Context moduleContext = createModuleContext(hostContext);
            ConfigStore configStore = new ConfigStore(hostContext);

            ModuleResourceMenuFallback.INSTANCE.install(resolveHostClassLoader(hostContext, ready));

            DexInstallScheduler.runDexKitTask(() -> {
                // 3. 初始化 DexKit。优先使用 Tinker 之后的运行时 ClassLoader。
                String apkPath = ready.getApplicationInfo().sourceDir;
                ClassLoader hostClassLoader = resolveHostClassLoader(hostContext, ready);
                DexKitBridge dexKit = createDexKitBridge(hostClassLoader, apkPath);
                DexFinder finder = new DexFinder(dexKit, hostClassLoader, hostContext);
                WeChatImageApi.installMarsCdnManagerHook(
                        finder.marsCdnManagerClass,
                        message -> HLog.e("[Hchat:WechatApi] " + message));

                // 4. 创建共享 DexKit 服务
                DexBridgeHolder dexBridgeHolder = new DexBridgeHolder(
                        dexKit, finder, hostClassLoader, apkPath);
                ScriptPluginAgentLocalReverseTools.install(dexBridgeHolder, hostContext);

                // 5. 创建统一上下文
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

                // 6. 注册并安装所有功能模块
                featureManager = FeatureRegistry.createDefaultManager();
                featureManager.installAll(featureContext);

                // codex 网页版保活：微信进程重启后把上次开着的服务自动拉回来
                CodexWebGuard.INSTANCE.restore(hostContext);

                // 7. 防崩兜底：微信 8.0.76 消息描述文本方法对 null 调 isEmpty() 崩溃（收到特殊小程序电商卡片消息触发）
                installMsgDescTextFallback(finder);
            });

        } catch (Throwable e) {
            HLog.e(TAG + " 初始化失败: " + e, e);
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
                    HookRegistry.get().hook(method, new MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getThrowable() instanceof NullPointerException) param.setResult("");
                        }
                    });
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
            // 仅缓存轻量入口；实际查询才加载，连续空闲 30 秒后释放 native 分析资源。
            DexKitBridge bridge = DexKitBridge.createManaged(apkPath, 30_000L);
            DEXKIT_BRIDGES.put(key, bridge);
            return bridge;
        }
    }

    private boolean isTinkerClassLoader(ClassLoader classLoader) {
        if (classLoader == null) return false;
        String text = String.valueOf(classLoader);
        return text.contains("/tinker/") || text.contains("DelegateLastClassLoader");
    }
}
