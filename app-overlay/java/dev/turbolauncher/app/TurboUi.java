package dev.turbolauncher.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;

import com.kdt.mcgui.ProgressLayout;

import dev.turbolauncher.core.LaunchPlan;
import dev.turbolauncher.core.TurboCore;
import dev.turbolauncher.core.TurboException;
import dev.turbolauncher.core.TurboFactory;
import dev.turbolauncher.runtime.AndroidDeviceProbe;

import net.kdt.pojavlaunch.PojavProfile;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.progresskeeper.ProgressKeeper;
import net.kdt.pojavlaunch.progresskeeper.ProgressListener;
import net.kdt.pojavlaunch.progresskeeper.TaskCountListener;
import net.kdt.pojavlaunch.value.MinecraftAccount;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Экран TurboLauncher поверх экрана движка. Вход в аккаунт и тонкие настройки остаются за движком. */
public final class TurboUi {
    public static final String VERSION = "0.1.0";
    private static final String TAG = "TurboUi";
    private static final String HOST = "turbo.launcher.local";
    private static final String[] TASKS = {
            ProgressLayout.DOWNLOAD_MINECRAFT, ProgressLayout.UNPACK_RUNTIME, ProgressLayout.INSTALL_MODPACK,
            ProgressLayout.AUTHENTICATE_MICROSOFT, ProgressLayout.DOWNLOAD_VERSION_LIST
    };
    private static final int FILE_REQUEST = 7710;

    private static TurboUi current;

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Изменения сборок идут строго по очереди, чтение — параллельно. */
    private final ExecutorService changes = Executors.newSingleThreadExecutor();
    private final ExecutorService reads = Executors.newFixedThreadPool(3);
    private final Map<String, ProgressListener> listeners = new HashMap<>();
    private final TaskCountListener taskCount;
    private final TurboCore core;
    private WebView web;
    private Button back;
    private ValueCallback<Uri[]> fileCallback;
    private String accountBefore;
    private boolean loaded;

    // ---- вызывается из LauncherActivity ----

    public static void attach(Activity activity) {
        if (current != null) current.destroy();
        current = new TurboUi(activity);
        current.show();
    }

    public static void resumed(Activity activity) {
        TurboUi ui = current;
        if (ui != null && ui.activity == activity && ui.loaded) ui.js("window.turboResume&&turboResume()");
    }

    /** true — нажатие «Назад» обработано здесь. */
    public static boolean backPressed(Activity activity) {
        TurboUi ui = current;
        if (ui == null || ui.activity != activity || ui.web.getVisibility() != View.VISIBLE) return false;
        if (!ui.loaded) return false;
        ui.web.evaluateJavascript("window.turboBack?turboBack():false", handled -> {
            if (!"true".equals(handled)) activity.moveTaskToBack(true);
        });
        return true;
    }

    public static void activityResult(Activity activity, int request, int result, Intent data) {
        TurboUi ui = current;
        if (ui == null || request != FILE_REQUEST || ui.fileCallback == null) return;
        ui.fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
        ui.fileCallback = null;
    }

    public static void destroyed(Activity activity) {
        if (current != null && current.activity == activity) {
            current.destroy();
            current = null;
        }
    }

    private TurboUi(Activity activity) {
        this.activity = activity;
        File home = new File(Tools.DIR_GAME_HOME);
        core = TurboFactory.create(home, new File(Tools.DIR_HOME_VERSION),
                "TurboLauncher/" + VERSION + " (Android; " + activity.getPackageName() + ")",
                () -> activity.getAssets().open("turbo-mods/PocketUI.jar"));
        taskCount = count -> {
            if (count == 0) progress("", -1);
        };
    }

    @SuppressLint({"SetJavaScriptEnabled", "SetTextI18n"})
    private void show() {
        web = new WebView(activity);
        web.setBackgroundColor(Color.rgb(25, 27, 29));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "TurboNative");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    activity.startActivityForResult(params.createIntent(), FILE_REQUEST);
                    return true;
                } catch (RuntimeException e) {
                    Log.w(TAG, "Нет приложения для выбора картинки", e);
                    fileCallback = null;
                    return false;
                }
            }
        });
        activity.addContentView(web, new FrameLayout.LayoutParams(-1, -1));

        back = new Button(activity);
        back.setText("← TurboLauncher");
        back.setAllCaps(false);
        back.setVisibility(View.GONE);
        back.setOnClickListener(v -> returnToTurbo());
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        int margin = Math.round(12 * activity.getResources().getDisplayMetrics().density);
        place.setMargins(margin, margin, margin, margin);
        activity.addContentView(back, place);

        ProgressKeeper.addTaskCountListener(taskCount);
        for (String task : TASKS) {
            ProgressListener listener = new ProgressListener() {
                @Override public void onProgressStarted() {}

                @Override public void onProgressUpdated(int value, int resid, Object... args) {
                    progress(describe(resid, args), value > 0 ? value / 100f : -1);
                }

                @Override public void onProgressEnded() {}
            };
            listeners.put(task, listener);
            ProgressKeeper.addListener(task, listener);
        }
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private String describe(int resid, Object[] args) {
        try {
            if (resid <= 0) return "Готовлю игру";
            return args == null || args.length == 0 ? activity.getString(resid) : activity.getString(resid, args);
        } catch (RuntimeException e) {
            return "Готовлю игру";
        }
    }

    private void destroy() {
        ProgressKeeper.removeTaskCountListener(taskCount);
        for (Map.Entry<String, ProgressListener> entry : listeners.entrySet()) {
            ProgressKeeper.removeListener(entry.getKey(), entry.getValue());
        }
        main.removeCallbacksAndMessages(null);
        changes.shutdown();
        reads.shutdown();
        web.destroy();
    }

    private void js(String script) {
        main.post(() -> {
            if (current == this) web.evaluateJavascript(script, null);
        });
    }

    private void progress(String text, float part) {
        js("window.turboProgress&&turboProgress(" + JSONObject.quote(text) + "," + part + ")");
    }

    private void reply(String id, boolean good, String text) {
        js("turboReply(" + JSONObject.quote(id) + "," + good + "," + JSONObject.quote(text) + ")");
    }

    // ---- экран движка ----

    private void openEngine(boolean login) {
        accountBefore = accountName();
        web.setVisibility(View.GONE);
        back.setVisibility(View.VISIBLE);
        if (login) {
            ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
            main.postDelayed(this::watchLogin, 1000);
        }
    }

    /** После входа возвращаемся сами, чтобы игрок не искал дорогу назад. */
    private void watchLogin() {
        if (web.getVisibility() == View.VISIBLE) return;
        String now = accountName();
        if (now != null && !now.equals(accountBefore)) returnToTurbo();
        else main.postDelayed(this::watchLogin, 1000);
    }

    private void returnToTurbo() {
        back.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        js("turboResume()");
    }

    private String accountName() {
        MinecraftAccount account = PojavProfile.getCurrentProfileContent(activity, null);
        return account == null ? null : account.username;
    }

    // ---- запуск игры ----

    private void play(JSONObject args) throws IOException, JSONException {
        if (accountName() == null) throw new TurboException("Сначала войдите в аккаунт Microsoft.", null);
        if (ProgressKeeper.hasOngoingTasks()) throw new TurboException("Дождитесь конца загрузки.", null);
        JSONObject controls = args.getJSONObject("controls");
        LaunchPlan plan = core.prepareLaunch(args.getString("build"), AndroidDeviceProbe.INSTANCE.read(activity),
                controls.optInt("inv") == 1);

        SharedPreferences.Editor edit = LauncherPreferences.DEFAULT_PREF.edit();
        for (Map.Entry<String, Object> entry : plan.getPreferences().entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Boolean) edit.putBoolean(entry.getKey(), (Boolean) value);
            else if (value instanceof Integer) edit.putInt(entry.getKey(), (Integer) value);
            else throw new IllegalStateException("Неизвестный тип настройки " + entry.getKey());
        }
        edit.putBoolean("disableGestures", controls.optInt("tap", 1) == 0);
        edit.putInt("mousespeed", controls.optInt("sens", 100));
        edit.putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, plan.getBuildId());
        // Игра работает в отдельном процессе и читает настройки с диска, поэтому commit, а не apply.
        if (!edit.commit()) throw new TurboException("Не удалось сохранить настройки. Проверьте свободное место.", null);
        LauncherPreferences.loadPreferences(activity);

        LauncherProfiles.load();
        MinecraftProfile profile = LauncherProfiles.mainProfileJson.profiles.get(plan.getBuildId());
        if (profile == null) profile = new MinecraftProfile();
        profile.name = plan.getName();
        profile.lastVersionId = plan.getVersionId();
        profile.gameDir = Tools.LAUNCHERPROFILES_RTPREFIX + plan.getGameDir();
        profile.javaArgs = plan.getJavaArgs();
        profile.pojavRendererName = plan.getRenderer();
        LauncherProfiles.mainProfileJson.profiles.put(plan.getBuildId(), profile);
        LauncherProfiles.write();

        controls.put("pocket", plan.getPocketUi());
        Tools.write(TurboGame.controlsFile().getAbsolutePath(), controls.toString());
        main.post(() -> ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true));
    }

    private final class Bridge {
        @JavascriptInterface
        public void call(String id, String method, String args) {
            switch (method) {
                case "login": main.post(() -> openEngine(true)); reply(id, true, "null"); return;
                case "engine": main.post(() -> openEngine(false)); reply(id, true, "null"); return;
                case "state": case "mods": case "search": case "snapshots": case "crash":
                    reads.execute(() -> run(id, method, args)); return;
                default: changes.execute(() -> run(id, method, args));
            }
        }

        private void run(String id, String method, String args) {
            try {
                if ("play".equals(method)) {
                    play(new JSONObject(args));
                    reply(id, true, "null");
                    return;
                }
                String result = core.call(method, args, AndroidDeviceProbe.INSTANCE.read(activity), TurboUi.this::progress);
                if ("state".equals(method)) {
                    result = new JSONObject(result).put("account", accountName()).put("version", VERSION).toString();
                }
                reply(id, true, result);
            } catch (TurboException e) {
                Log.w(TAG, method, e);
                reply(id, false, e.getMessage());
            } catch (Exception e) {
                Log.e(TAG, method, e);
                String text = e.getMessage();
                reply(id, false, text == null ? "Неизвестная ошибка: " + e.getClass().getSimpleName() : text);
            }
        }
    }

    /** Показывает только файлы из APK и картинки модов с Modrinth. */
    private final class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if ("cdn.modrinth.com".equals(uri.getHost()) && "https".equals(uri.getScheme())) return null;
            String path = uri.getPath();
            if (HOST.equals(uri.getHost()) && path != null && !path.contains("..")) {
                try {
                    return new WebResourceResponse(mime(path), "utf-8", activity.getAssets().open("turbo" + path));
                } catch (IOException e) {
                    Log.w(TAG, "Нет файла " + path);
                }
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            loaded = true;
        }

        private String mime(String path) {
            if (path.endsWith(".html")) return "text/html";
            if (path.endsWith(".css")) return "text/css";
            if (path.endsWith(".jpg")) return "image/jpeg";
            if (path.endsWith(".woff2")) return "font/woff2";
            return "application/octet-stream";
        }
    }
}
