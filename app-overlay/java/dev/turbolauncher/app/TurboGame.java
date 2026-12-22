package dev.turbolauncher.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Base64;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import net.kdt.pojavlaunch.GrabListener;
import net.kdt.pojavlaunch.LwjglGlfwKeycode;
import net.kdt.pojavlaunch.MainActivity;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.MCOptionUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.lwjgl.glfw.CallbackBridge;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Кнопки TurboLauncher поверх игры. Каждая кнопка — отдельный View, поэтому можно одновременно
 * идти, прыгать и крутить камеру: касания мимо кнопок уходят в игру.
 */
@SuppressLint("ViewConstructor")
public final class TurboGame extends FrameLayout implements GrabListener, MCOptionUtils.MCOptionListener {
    private static final int GLASS = 0, BLOCK = 1, OUTLINE = 2;

    private final MainActivity activity;
    private final JSONObject icons, labels;
    private final int style, accent;
    private final float dp;
    private final List<View> inGame = new ArrayList<>(), inMenu = new ArrayList<>();
    private final Set<Integer> held = new LinkedHashSet<>();
    private View pocket;

    public static File controlsFile() {
        return new File(Tools.DIR_GAME_HOME, "turbo-controls.json");
    }

    /** Вызывается, когда движок загрузил свою раскладку: прячем её и ставим нашу.
     * @return true, если работает раскладка TurboLauncher */
    public static boolean attach(MainActivity activity, ControlLayout layout) {
        File file = controlsFile();
        if (!file.isFile()) return false;
        if (layout.findViewWithTag("turbo") != null) return true;
        try {
            TurboGame game = new TurboGame(activity, new JSONObject(Tools.read(file.getAbsolutePath())));
            game.setTag("turbo");
            layout.setControlVisible(false);
            layout.addView(game, new LayoutParams(-1, -1));
            CallbackBridge.addGrabListener(game);
            MCOptionUtils.addMCOptionListener(game);
            return true;
        } catch (IOException | JSONException | RuntimeException e) {
            Log.e("TurboGame", "Раскладка повреждена, остаются кнопки движка", e);
            return false;
        }
    }

    private TurboGame(MainActivity activity, JSONObject config) throws JSONException {
        super(activity);
        this.activity = activity;
        dp = getResources().getDisplayMetrics().density;
        style = config.optInt("style");
        accent = Color.parseColor(config.optString("accent", "#7fe0cd"));
        icons = config.getJSONObject("icons");
        labels = config.getJSONObject("labels");
        setTranslationZ(2 * dp);
        setMotionEventSplittingEnabled(true);

        boolean hasPocket = config.optBoolean("pocket");
        boolean cross = config.optInt("pad") == 1;
        JSONArray keys = config.getJSONArray("keys");
        for (int i = 0; i < keys.length(); i++) {
            JSONObject key = keys.getJSONObject(i);
            String action = key.getString("a");
            if (hasPocket && action.equals("inv")) continue;
            if (action.equals("move") && cross) addCross(key);
            else add(action.equals("move") ? new Stick(activity) : new Key(activity, key), key, inGame);
        }
        if (hasPocket) {
            pocket = new Tap(activity, () -> press(LwjglGlfwKeycode.GLFW_KEY_E));
            addView(pocket, new LayoutParams(0, 0));
            inGame.add(pocket);
        }
        // В меню кнопки движения не нужны, остаются «назад», клавиатура и настройки движка.
        addMenuKey(0, "l", () -> press(LwjglGlfwKeycode.GLFW_KEY_ESCAPE), inMenu);
        addMenuKey(1, "Абв", MainActivity::switchKeyboardState, inMenu);
        addMenuKey(2, "⚙", activity::onClickedMenu, null);
    }

    private void add(View view, JSONObject key, List<View> group) {
        view.setTag(key);
        view.setAlpha(key.optInt("o", 90) / 100f);
        int size = Math.round((float) key.optDouble("s", 48) * dp);
        addView(view, new LayoutParams(size, size));
        group.add(view);
    }

    /** Крестовина: пять кнопок, которые живут на месте одной большой. */
    private void addCross(JSONObject key) throws JSONException {
        Cross cross = new Cross(activity);
        add(cross, key, inGame);
    }

    private void addMenuKey(int place, String label, Runnable action, List<View> group) {
        Tap tap = new Tap(activity, action);
        tap.label = label;
        int size = Math.round(38 * dp);
        LayoutParams params = new LayoutParams(size, size);
        params.leftMargin = Math.round((8 + place * 44) * dp);
        params.topMargin = Math.round(8 * dp);
        tap.setAlpha(group == null ? .55f : .9f);
        addView(tap, params);
        if (group != null) group.add(tap);
    }

    // ---- положение ----

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        post(this::place);
    }

    private void place() {
        int width = getWidth(), height = getHeight();
        if (width == 0 || height == 0) return;
        for (int i = 0; i < getChildCount(); i++) {
            View view = getChildAt(i);
            if (!(view.getTag() instanceof JSONObject)) continue;
            JSONObject key = (JSONObject) view.getTag();
            LayoutParams params = (LayoutParams) view.getLayoutParams();
            float half = params.width / 2f;
            float x = clamp((float) key.optDouble("x", 50) * width / 100f, half, width - half);
            float y = clamp((float) key.optDouble("y", 50) * height / 100f, half, height - half);
            params.leftMargin = Math.round(x - half);
            params.topMargin = Math.round(y - half);
            view.setLayoutParams(params);
        }
        if (pocket != null) {
            // Мод рисует кнопку вплотную к хотбару: 91 точка от центра, размер 22 на 22.
            float scale = MCOptionUtils.getMcScale() / LauncherPreferences.PREF_SCALE_FACTOR;
            LayoutParams params = (LayoutParams) pocket.getLayoutParams();
            params.width = Math.round(22 * scale);
            params.height = Math.round(22 * scale);
            params.leftMargin = Math.round(width / 2f + 91 * scale);
            params.topMargin = height - params.height;
            pocket.setLayoutParams(params);
        }
    }

    private static float clamp(float value, float low, float high) {
        return high < low ? (low + high) / 2 : Math.max(low, Math.min(high, value));
    }

    @Override
    public void onOptionChanged() {
        post(this::place);
    }

    @Override
    public void onGrabState(boolean grabbing) {
        post(() -> {
            if (!grabbing) releaseAll();
            for (View view : inGame) view.setVisibility(grabbing ? VISIBLE : GONE);
            for (View view : inMenu) view.setVisibility(grabbing ? GONE : VISIBLE);
            place();
        });
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        CallbackBridge.removeGrabListener(this);
    }

    // ---- ввод ----

    /** Коды мыши хранятся отрицательными числами, колесо — отдельно. */
    private static int code(String action, String key) {
        switch (action) {
            case "jump": return LwjglGlfwKeycode.GLFW_KEY_SPACE;
            case "crouch": return LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT;
            case "sprint": return LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL;
            case "inv": return LwjglGlfwKeycode.GLFW_KEY_E;
            case "chat": return LwjglGlfwKeycode.GLFW_KEY_T;
            case "pause": return LwjglGlfwKeycode.GLFW_KEY_ESCAPE;
            case "drop": return LwjglGlfwKeycode.GLFW_KEY_Q;
            case "swap": return LwjglGlfwKeycode.GLFW_KEY_F;
            case "cam": return LwjglGlfwKeycode.GLFW_KEY_F5;
            case "shot": return LwjglGlfwKeycode.GLFW_KEY_F2;
            case "f3": return LwjglGlfwKeycode.GLFW_KEY_F3;
            case "tab": return LwjglGlfwKeycode.GLFW_KEY_TAB;
            case "hit": return -1 - LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT;
            case "use": return -1 - LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT;
            case "pick": return -1 - LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE;
            case "key": return keyboard(key);
            default: return 0;
        }
    }

    private static int keyboard(String key) {
        if (key.length() == 1) return key.charAt(0);
        switch (key) {
            case "TAB": return LwjglGlfwKeycode.GLFW_KEY_TAB;
            case "SHIFT": return LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT;
            case "CTRL": return LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL;
            case "ALT": return LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT;
            case "SPACE": return LwjglGlfwKeycode.GLFW_KEY_SPACE;
            case "ESC": return LwjglGlfwKeycode.GLFW_KEY_ESCAPE;
            default: return key.matches("F\\d{1,2}") ? LwjglGlfwKeycode.GLFW_KEY_F1 - 1 + Integer.parseInt(key.substring(1)) : 0;
        }
    }

    private void send(int code, boolean down) {
        if (code == 0 || (down ? !held.add(code) : !held.remove(code))) return;
        if (code < 0) {
            CallbackBridge.sendMouseButton(-1 - code, down);
            return;
        }
        CallbackBridge.sendKeyPress(code, CallbackBridge.getCurrentMods(), down);
        CallbackBridge.setModifiers(code, down);
    }

    private void press(int code) {
        send(code, true);
        send(code, false);
    }

    private void releaseAll() {
        for (int code : new ArrayList<>(held)) send(code, false);
        for (int i = 0; i < getChildCount(); i++) {
            View view = getChildAt(i);
            view.setPressed(false);
            if (view instanceof Key) ((Key) view).on = false;
            if (view instanceof Mover) ((Mover) view).reset();
            view.invalidate();
        }
    }

    // ---- рисование ----

    private abstract class Face extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box = new RectF();

        Face(Context context) {
            super(context);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setFakeBoldText(true);
        }

        void plate(Canvas canvas, float left, float top, float size, boolean on) {
            float edge = Math.max(1, 1.5f * dp);
            box.set(left + edge, top + edge, left + size - edge, top + size - edge);
            paint.setStyle(Paint.Style.FILL);
            float round = style == GLASS ? size * .26f : style == BLOCK ? 0 : style == OUTLINE ? size / 2 : Math.min(12 * dp, size * .26f);
            if (style == BLOCK) {
                paint.setColor(on ? 0xCCE6EBEE : 0xA88C9298);
                canvas.drawRect(box, paint);
                paint.setColor(0x59FFFFFF);
                canvas.drawRect(box.left, box.top, box.right, box.top + 2 * dp, paint);
                canvas.drawRect(box.left, box.top, box.left + 2 * dp, box.bottom, paint);
                paint.setColor(0x4D000000);
                canvas.drawRect(box.left, box.bottom - 2 * dp, box.right, box.bottom, paint);
                canvas.drawRect(box.right - 2 * dp, box.top, box.right, box.bottom, paint);
                stroke(canvas, 0xCC23272A, 2 * dp, 0);
                return;
            }
            if (style == GLASS) paint.setColor(on ? accent : 0x30FFFFFF);
            else if (style == OUTLINE) paint.setColor(on ? accent : 0);
            else paint.setColor(on ? accent : 0xB8101416);
            canvas.drawRoundRect(box, round, round, paint);
            if (style == GLASS) stroke(canvas, 0xA6FFFFFF, edge, round);
            else if (style == OUTLINE) stroke(canvas, 0xFFFFFFFF, 2.5f * dp, round);
            else if (!on) {
                canvas.save();
                canvas.clipRect(box.left, box.bottom - 4 * dp, box.right, box.bottom);
                paint.setColor(accent);
                canvas.drawRoundRect(box, round, round, paint);
                canvas.restore();
            }
        }

        private void stroke(Canvas canvas, int color, float width, float round) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(width);
            paint.setColor(color);
            canvas.drawRoundRect(box, round, round, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        void sign(Canvas canvas, String icon, String text, float left, float top, float size, boolean on) {
            boolean dark = style == BLOCK || on && luminance(accent) > .2;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dark ? 0xFF14191B : Color.WHITE);
            String rows = icon == null ? "" : icons.optString(icon);
            if (!rows.isEmpty()) {
                String[] lines = rows.split("\\|");
                float cell = size * .56f / 7;
                float x0 = left + (size - cell * 7) / 2, y0 = top + (size - cell * 7) / 2;
                paint.setAntiAlias(false);
                for (int y = 0; y < lines.length; y++) {
                    for (int x = 0; x < lines[y].length(); x++) {
                        if (lines[y].charAt(x) == '#') {
                            canvas.drawRect(Math.round(x0 + x * cell), Math.round(y0 + y * cell),
                                    Math.round(x0 + (x + 1) * cell), Math.round(y0 + (y + 1) * cell), paint);
                        }
                    }
                }
                paint.setAntiAlias(true);
                return;
            }
            paint.setTextSize(Math.min(15 * dp, size * .34f));
            float width = paint.measureText(text);
            if (width > size * .84f) paint.setTextSize(paint.getTextSize() * size * .84f / width);
            canvas.drawText(text, left + size / 2, top + size / 2 - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }

    private static double luminance(int color) {
        return (.2126 * Math.pow(Color.red(color) / 255.0, 2.2) + .7152 * Math.pow(Color.green(color) / 255.0, 2.2)
                + .0722 * Math.pow(Color.blue(color) / 255.0, 2.2));
    }

    private final class Key extends Face {
        final String action, text;
        final int code;
        final boolean sticky;
        final Bitmap picture;
        boolean on;

        Key(Context context, JSONObject key) {
            super(context);
            action = key.optString("a");
            String own = key.optString("key");
            text = own.isEmpty() ? labels.optString(action, action) : own;
            code = code(action, own);
            sticky = key.optInt("hold") == 1;
            picture = decode(key.optString("img"));
        }

        private Bitmap decode(String url) {
            int comma = url.indexOf(',');
            if (!url.startsWith("data:image/") || comma < 0) return null;
            try {
                byte[] bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean active = on || isPressed();
            float size = getWidth();
            float inset = active ? size * .05f : 0;
            if (picture != null) {
                box.set(inset, inset, size - inset, size - inset);
                canvas.drawBitmap(picture, null, box, paint);
                return;
            }
            plate(canvas, inset, inset, size - inset * 2, active);
            sign(canvas, action, text, inset, inset, size - inset * 2, active);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (action.equals("up") || action.equals("down")) {
                        CallbackBridge.sendScroll(0, action.equals("up") ? 1 : -1);
                    } else if (sticky) {
                        on = !on;
                        send(code, on);
                    } else {
                        send(code, true);
                    }
                    setPressed(true);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!sticky) send(code, false);
                    setPressed(false);
                    invalidate();
                    // Чат без клавиатуры бесполезен, поэтому открываем её сразу.
                    if (action.equals("chat") && event.getActionMasked() == MotionEvent.ACTION_UP) {
                        TurboGame.this.postDelayed(MainActivity::switchKeyboardState, 250);
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Кнопка с одним действием на касание. Без подписи она невидима: рисунок даёт мод. */
    private final class Tap extends Face {
        private final Runnable action;
        String label;

        Tap(Context context, Runnable action) {
            super(context);
            this.action = action;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (label == null) return;
            plate(canvas, 0, 0, getWidth(), isPressed());
            sign(canvas, label, label, 0, 0, getWidth(), isPressed());
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int kind = event.getActionMasked();
            if (kind == MotionEvent.ACTION_DOWN) setPressed(true);
            if (kind == MotionEvent.ACTION_UP || kind == MotionEvent.ACTION_CANCEL) setPressed(false);
            if (kind == MotionEvent.ACTION_UP) action.run();
            invalidate();
            return true;
        }
    }

    private abstract class Mover extends Face {
        float dx, dy;

        Mover(Context context) {
            super(context);
        }

        void steer(float x, float y, float dead) {
            dx = x;
            dy = y;
            send(LwjglGlfwKeycode.GLFW_KEY_W, y < -dead);
            send(LwjglGlfwKeycode.GLFW_KEY_S, y > dead);
            send(LwjglGlfwKeycode.GLFW_KEY_A, x < -dead);
            send(LwjglGlfwKeycode.GLFW_KEY_D, x > dead);
            invalidate();
        }

        void reset() {
            dx = dy = 0;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE:
                    float half = getWidth() / 2f;
                    float x = (event.getX() - half) / half, y = (event.getY() - half) / half;
                    float length = Math.max(1, (float) Math.hypot(x, y));
                    touched(x / length, y / length, event.getActionMasked() == MotionEvent.ACTION_DOWN);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    steer(0, 0, .3f);
                    return true;
                default:
                    return true;
            }
        }

        abstract void touched(float x, float y, boolean first);
    }

    private final class Stick extends Mover {
        Stick(Context context) {
            super(context);
        }

        @Override
        void touched(float x, float y, boolean first) {
            // Восемь направлений: слабый наклон в сторону не сбивает ход вперёд.
            float length = (float) Math.hypot(x, y);
            steer(x, y, length < .25f ? 2 : length * .38f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float size = getWidth(), knob = size * .46f;
            plate(canvas, 0, 0, size, false);
            plate(canvas, (size - knob) / 2 + dx * size * .27f, (size - knob) / 2 + dy * size * .27f, knob, dx != 0 || dy != 0);
        }
    }

    private final class Cross extends Mover {
        private boolean crouching;

        Cross(Context context) {
            super(context);
        }

        @Override
        void touched(float x, float y, boolean first) {
            if (first && Math.abs(x) < .33f && Math.abs(y) < .33f) {
                crouching = !crouching;
                send(LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT, crouching);
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                invalidate();
                return;
            }
            steer(x, y, .33f);
        }

        @Override
        void reset() {
            super.reset();
            crouching = false;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float step = getWidth() / 3f, gap = step * .05f, size = step - gap * 2;
            cell(canvas, step + gap, gap, size, "u", dy < -.33f);
            cell(canvas, gap, step + gap, size, "l", dx < -.33f);
            cell(canvas, step + gap, step + gap, size, "crouch", crouching);
            cell(canvas, step * 2 + gap, step + gap, size, "r", dx > .33f);
            cell(canvas, step + gap, step * 2 + gap, size, "d", dy > .33f);
        }

        private void cell(Canvas canvas, float x, float y, float size, String icon, boolean on) {
            plate(canvas, x, y, size, on);
            sign(canvas, icon, "", x, y, size, on);
        }
    }
}
