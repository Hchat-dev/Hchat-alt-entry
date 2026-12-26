// Isolated JVM regressions: compile production lifecycle code against small framework stubs.
// Does not invoke Gradle or build an APK.
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawnSync } = require('node:child_process');
const lib = process.argv[2] || process.env.KOTLIN_LIB_DIR;
if (!lib) throw new Error('Pass the directory containing Kotlin compiler, stdlib and dependency JARs.');
const jars = fs.readdirSync(lib).filter(name => /^(kotlin-compiler-embeddable-|kotlin-stdlib-|kotlin-reflect-|kotlin-script-runtime-|kotlinx-coroutines-core-jvm-|annotations-|trove4j-).*\.jar$/.test(name));
const stdlib = jars.find(name => /^kotlin-stdlib-[0-9]/.test(name));
if (!stdlib || !jars.some(name => name.startsWith('kotlin-compiler-embeddable-'))) throw new Error('Missing Kotlin compiler or stdlib');
const java = process.env.JAVA || 'java';
const root = path.resolve(__dirname, '..');
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'hchat-lifecycle-tests-'));
const stub = 'scripts/tests/script_lifecycle/';
function reloadFeature(folder, type, id, installer) {
    const source = path.join(output, type + '.kt');
    const install = installer ? 'fun ' + installer + '(context: Context, loader: ClassLoader) = context.install(ID, loader)' : '';
    fs.writeFileSync(source, [
        'package h.Hchat.hooks.items.' + folder,
        'import android.content.Context',
        'object ' + type + ' {',
        '    const val ID = "' + id + '"',
        '    fun isEnabled(context: Context) = ID in context.enabled',
        '    ' + install,
        '}'
    ].join('\n'));
    return source;
}
const tests = [
    ['hooks', 'HookRegistryRegressionKt', [
        'app/src/main/java/h/Hchat/hooks/core/HookRegistry.kt',
        'app/src/main/java/h/Hchat/hooks/core/HookMonitor.kt',
        'app/src/main/java/h/Hchat/hooks/core/MainHotReload.kt',
        'app/src/main/java/h/Hchat/hooks/core/ReloadReport.kt',
        'app/src/main/java/h/Hchat/hooks/core/RuntimeStats.kt',
        'app/src/main/java/h/Hchat/hooks/core/LiveHookFeature.kt',
        'scripts/tests/message_block/ReflectionStub.kt',
        'scripts/tests/hook_registry/ReloadContext.kt',
        'scripts/tests/hook_registry/ReloadPreferences.kt',
        'scripts/tests/hook_registry/LiveFeatureStub.kt',
        'scripts/tests/hook_registry/MainHotReloadRegression.kt',
        reloadFeature('tablet', 'WeChatTabletFeature', 'tablet'),
        reloadFeature('hotupdate', 'DisableHotUpdateFeature', 'disable_hot_update'),
        reloadFeature('moments', 'RemoveMomentsAdsFeature', 'remove_moments_ads', 'install'),
        reloadFeature('statuslimit', 'StatusTextLimitFeature', 'status_text_limit', 'install'),
        reloadFeature('miniprogramvideoad', 'SkipMiniProgramVideoAdsFeature', 'skip_mini_program_video_ads', 'install'),
        reloadFeature('autooriginal', 'AutoOriginalImageFeature', 'auto_original_image', 'install'),
        reloadFeature('miniprogramsplashad', 'SkipGlobalMiniProgramSplashAdsFeature', 'skip_global_mini_program_splash_ads', 'installCached'),
        reloadFeature('fakelocation', 'FakeLocationFeature', 'fake_location', 'installCached'),
        reloadFeature('patblock', 'PatBlockFeature', 'disable_pat', 'installCached'),
        reloadFeature('typingreport', 'TypingReportBlockFeature', 'block_typing_report', 'installCached'),
        reloadFeature('callmedialimit', 'CallMediaLimitFeature', 'call_media_limit', 'installCached'),
        reloadFeature('fakescancamera', 'FakeScanCameraFeature', 'fake_scan_camera', 'installCached'),
        reloadFeature('fakevoiceduration', 'FakeVoiceDurationFeature', 'fake_voice_duration', 'installCached'),
        'scripts/tests/hook_registry/HookRegistryRegression.kt'
    ]],
    ['delays', 'h.Hchat.hooks.items.script.DelayRegressionKt', [
        'app/src/main/java/h/Hchat/hooks/items/script/ScriptDelayScope.kt',
        stub + 'AndroidStub.kt', stub + 'HLogStub.kt', stub + 'DelayRegression.kt'
    ]],
    ['messages', 'h.Hchat.hooks.items.script.MessageRegressionKt', [
        'app/src/main/java/h/Hchat/hooks/items/script/ScriptMessageHook.kt',
        ...['AndroidStub', 'HLogStub', 'FeatureStub', 'FinderStub', 'MessageApiStub', 'ScriptRuntimeStub', 'MessageRegression'].map(name => stub + name + '.kt')
    ]],
    ['reload-feedback', 'ReloadFeedbackRegressionKt', [
        'app/src/main/java/h/Hchat/reload/ReloadFeedback.kt',
        'scripts/tests/reload_feedback/AndroidContext.kt',
        'scripts/tests/reload_feedback/AndroidOs.kt',
        'scripts/tests/reload_feedback/HLogStub.kt',
        'scripts/tests/reload_feedback/ReloadFeedbackRegression.kt'
    ]]
];
function run(args, command = java) {
    const result = spawnSync(command, args, { cwd: root, encoding: 'utf8', timeout: 60_000 });
    if (result.stdout) process.stdout.write(result.stdout);
    if (result.stderr) process.stderr.write(result.stderr);
    if (result.error || result.status !== 0) throw result.error || new Error('JVM check failed: ' + result.status);
}
const hookClasses = path.join(output, 'hook-classes');
run(['-encoding', 'UTF-8', '-d', hookClasses,
    'scripts/tests/hook_registry/XposedInterface.java',
    'scripts/tests/redpacket_logging/Log.java',
    'app/src/main/java/h/Hchat/utils/HLog.java',
    'app/src/main/java/h/Hchat/hooks/core/MethodHook.java'], process.env.JAVAC || 'javac');
for (const [name, main, sources] of tests) {
    const jar = path.join(output, name + '.jar');
    const classpath = [path.join(lib, stdlib), ...(name === 'hooks' ? [hookClasses] : [])].join(path.delimiter);
    run(['-Xmx256m', '-cp', jars.map(name => path.join(lib, name)).join(path.delimiter),
        'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect',
        '-classpath', classpath, '-d', jar, ...sources]);
    run(['-cp', jar + path.delimiter + classpath, main]);
    if (name === 'hooks') {
        run(['-cp', jar + path.delimiter + classpath, main, 'blocked']);
        run(['-cp', jar + path.delimiter + classpath, main, 'named']);
        run(['-cp', jar + path.delimiter + classpath, main, 'preflight']);
        run(['-cp', jar + path.delimiter + classpath, main, 'failed']);
        run(['-cp', jar + path.delimiter + classpath, 'MainHotReloadRegressionKt', output]);
    }
}
console.log('Test artifacts: ' + output);
