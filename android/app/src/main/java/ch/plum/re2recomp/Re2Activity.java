package ch.plum.re2recomp;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Runs Resident Evil 2 / Biohazard RE:2 via Clean-Room Cranelift Lazy JIT:
 * SDL3 hosts the Vulkan surface, input and audio; libmain.so hosts the Win64 runtime,
 * Cranelift ARM64 JIT, WASAPI audio sink, libadrenotools Vulkan loader, and Direct3D 11 via DXVK Native.
 */
public class Re2Activity extends SDLActivity {
    private PadView padView;
    private TextView fpsHud;
    private long fpsLastCount, fpsLastTime;
    private int touchMouseButtons, hardwareMouseButtons, sentMouseButtons;
    private final Runnable fpsPoll = new Runnable() {
        @Override public void run() {
            if (fpsHud == null) return;
            long count = nativeRenderedFrames();
            long now = android.os.SystemClock.elapsedRealtime();
            if (fpsLastTime != 0 && count >= fpsLastCount && now > fpsLastTime && count > 0) {
                double rate = 1000.0 * (count - fpsLastCount) / (now - fpsLastTime);
                fpsHud.setText(getString(R.string.hud_fps, rate));
                fpsHud.setVisibility(View.VISIBLE);
            }
            fpsLastCount = count; fpsLastTime = now;
            bootHandler.postDelayed(this, 1000);
        }
    };
    private String touchMode = "auto";
    private LinearLayout bootOverlay;
    private TextView bootTitleView, bootSubView;
    private final long bootStarted = android.os.SystemClock.elapsedRealtime();
    private long lastBootLog;
    private final Handler bootHandler = new Handler(Looper.getMainLooper());
    private final Runnable bootPoll = new Runnable() {
        @Override public void run() {
            if (bootOverlay == null) return;
            long[] st = null;
            try { st = nativeBootStats(); } catch (Throwable ignored) { }
            if (st != null && st.length >= 3) {
                if (st[2] > 0) {
                    bootOverlay.setVisibility(View.GONE);
                    return;
                }
                long comp = st[0], cached = st[1];
                long elapsed = (android.os.SystemClock.elapsedRealtime() - bootStarted) / 1000;
                bootTitleView.setText(getString(elapsed >= 120 ? R.string.boot_sd7_stalled : R.string.boot_sd7_elapsed, elapsed));
                if (elapsed >= lastBootLog + 15) {
                    lastBootLog = elapsed;
                    Log.i("RE2Recomp", "Startup: " + elapsed + "s, compiled=" + comp + ", cached=" + cached + ", presents=0");
                }
                if (comp > 0) {
                    bootSubView.setText(getString(R.string.boot_jit_compiling, comp, cached));
                } else if (cached > 0) {
                    bootSubView.setText(getString(R.string.boot_jit_cached, cached));
                }
            }
            bootHandler.postDelayed(this, 400);
        }
    };

    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    static boolean hasBundledAot(android.content.Context ctx) {
        try {
            String[] list = ctx.getAssets().list("aot");
            if (list != null) {
                for (String f : list) {
                    if (f != null && f.endsWith(".bin")) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    static void seedBundledAotCache(android.content.Context ctx, File cacheDir) {
        if (ctx == null || cacheDir == null) return;
        try {
            String[] list = ctx.getAssets().list("aot");
            if (list == null || list.length == 0) return;
            if (!cacheDir.exists()) cacheDir.mkdirs();
            byte[] buf = new byte[262144];
            for (String name : list) {
                if (name == null || !name.endsWith(".bin")) continue;
                File out = new File(cacheDir, name);
                long assetLen = -1;
                try (android.content.res.AssetFileDescriptor afd = ctx.getAssets().openFd("aot/" + name)) {
                    assetLen = afd.getLength();
                } catch (Throwable ignored) { }
                if (out.exists() && assetLen > 0 && out.length() >= assetLen) continue;
                File tmp = new File(cacheDir, name + ".tmp");
                try (InputStream is = ctx.getAssets().open("aot/" + name);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                if (out.exists()) out.delete();
                if (tmp.renameTo(out)) {
                    Log.i("RE2Recomp", "Seeded bundled ARM64 AOT bundle: " + out.getName() + " (" + (out.length() >> 20) + " MiB)");
                }
            }
        } catch (Throwable t) {
            Log.w("RE2Recomp", "seedBundledAotCache failed: " + t);
        }
    }

    @Override protected String[] getArguments() {
        String g = getIntent() != null ? getIntent().getStringExtra("game_dir") : null;
        String u = getIntent() != null ? getIntent().getStringExtra("user_dir") : null;
        String userPath = u != null ? u : Launcher.userDir(this).getAbsolutePath();
        seedBundledAotCache(this, new File(userPath, "jit_cache"));
        return new String[] {
            g != null ? g : Launcher.gameDir(this).getAbsolutePath(),
            userPath
        };
    }

    static native void nativeSetPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);
    static native void nativeTap(float x, float y);
    static native void nativeLook(float dx, float dy);
    static native void nativeKey(int vk, boolean down);
    static native long[] nativeBootStats();
    static native long nativeRenderedFrames();
    static native void nativeMouseMove(float x, float y, boolean relative);
    static native void nativeMouseButtons(int mask);
    static native void nativeMouseWheel(int wheel);

    void setTouchMouseButtons(int mask) {
        touchMouseButtons = mask;
        publishMouseButtons();
    }
    private void publishMouseButtons() {
        int mask = touchMouseButtons | hardwareMouseButtons;
        if (mask != sentMouseButtons) {
            nativeMouseButtons(mask);
            sentMouseButtons = mask;
        }
    }
    private boolean routeMouse(MotionEvent event, boolean relative) {
        if (mSurface == null || padView == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            hardwareMouseButtons = 0; publishMouseButtons(); return true;
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE ||
                action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
                action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE ||
                action == MotionEvent.ACTION_SCROLL) {
            if (relative) {
                if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE)
                    nativeMouseMove(event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y), true);
            } else {
                nativeMouseMove(event.getX() / Math.max(1, padView.getWidth()),
                        event.getY() / Math.max(1, padView.getHeight()), false);
            }
            hardwareMouseButtons = event.getButtonState() & 7;
            publishMouseButtons();
            if (action == MotionEvent.ACTION_SCROLL) nativeMouseWheel(Math.round(event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120f));
            return true;
        }
        return false;
    }
    private void releaseInput() {
        if (padView != null) padView.release();
        hardwareMouseButtons = 0;
        if (sentMouseButtons != 0) publishMouseButtons();
        if (mSurface != null && mSurface.hasPointerCapture()) mSurface.releasePointerCapture();
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && routeMouse(event, false)) return true;
        return super.dispatchTouchEvent(event);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) releaseInput();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (mSurface == null) return;
        android.content.Intent in = getIntent();
        SharedPreferences prefs = getSharedPreferences(Launcher.PREFS, MODE_PRIVATE);
        touchMode = (in != null && in.hasExtra("touch_mode")) ? in.getStringExtra("touch_mode") : prefs.getString(Launcher.PREF_TOUCH, "auto");
        if (mLayout != null) {
            float[] positions = in == null ? null : in.getFloatArrayExtra(PadView.POSITION_KEY);
            padView = new PadView(this, touchMode,
                    positions != null ? positions : PadView.loadPositions(prefs), false);
            mLayout.addView(padView,
                    new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mSurface.setOnCapturedPointerListener((v, e) -> routeMouse(e, true));
            fpsHud = new TextView(this);
            fpsHud.setTextColor(Color.WHITE);
            fpsHud.setTextSize(11f);
            fpsHud.setPadding(12, 5, 12, 5);
            fpsHud.setBackgroundColor(Color.argb(145, 12, 18, 24));
            fpsHud.setVisibility(View.GONE);
            fpsHud.setClickable(false);
            RelativeLayout.LayoutParams flp = new RelativeLayout.LayoutParams(-2, -2);
            flp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            flp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            mLayout.addView(fpsHud, flp);
            bootHandler.postDelayed(fpsPoll, 1000);

            /* Non-blocking first-boot JIT compilation indicator; hides automatically on first Vulkan Present */
            bootOverlay = new LinearLayout(this);
            bootOverlay.setOrientation(LinearLayout.HORIZONTAL);
            bootOverlay.setGravity(Gravity.CENTER_VERTICAL);
            bootOverlay.setClickable(false);
            bootOverlay.setFocusable(false);
            int padH = Math.round(18 * getResources().getDisplayMetrics().density);
            int padV = Math.round(12 * getResources().getDisplayMetrics().density);
            bootOverlay.setPadding(padH, padV, padH, padV);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(205, 14, 16, 22));
            bg.setCornerRadius(14 * getResources().getDisplayMetrics().density);
            bg.setStroke(2, Color.argb(120, 218, 56, 58));
            bootOverlay.setBackground(bg);

            ProgressBar spinner = new ProgressBar(this);
            int spSize = Math.round(28 * getResources().getDisplayMetrics().density);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(spSize, spSize);
            spLp.rightMargin = Math.round(14 * getResources().getDisplayMetrics().density);
            bootOverlay.addView(spinner, spLp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            bootTitleView = new TextView(this);
            bootTitleView.setText(R.string.boot_jit_title);
            bootTitleView.setTextColor(Color.WHITE);
            bootTitleView.setTextSize(14f);
            bootSubView = new TextView(this);
            bootSubView.setText(R.string.boot_jit_init);
            bootSubView.setTextColor(Color.argb(210, 200, 205, 215));
            bootSubView.setTextSize(12f);
            col.addView(bootTitleView);
            col.addView(bootSubView);
            bootOverlay.addView(col);
            android.widget.Button cancelBoot = new android.widget.Button(this);
            cancelBoot.setText(R.string.boot_sd7_return);
            cancelBoot.setOnClickListener(v -> finish());
            bootOverlay.addView(cancelBoot);

            RelativeLayout.LayoutParams olp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.addRule(RelativeLayout.CENTER_IN_PARENT);
            mLayout.addView(bootOverlay, olp);
            bootHandler.postDelayed(bootPoll, 500);
        }

        /* Accessible saves in Android/media/<pkg>/saves */
        String saveDir = (in != null && in.hasExtra("save_dir")) ? in.getStringExtra("save_dir") : Launcher.saveDir(this).getAbsolutePath();
        nativeSetenv("W64_SAVEDIR", saveDir);

        /* Graphics preset & FPS cap */
        String preset = (in != null && in.hasExtra("gfx_preset")) ? in.getStringExtra("gfx_preset") : prefs.getString(Launcher.PREF_PRESET, "balanced");
        int fpsCap = (in != null && in.hasExtra("fps_cap")) ? in.getIntExtra("fps_cap", 60) : prefs.getInt(Launcher.PREF_FPS, 60);
        nativeSetenv("W64_GFX_PRESET", preset);
        nativeSetenv("W64_FPS_CAP", String.valueOf(fpsCap));
        int fsr = (in != null && in.hasExtra("fsr_mode")) ? in.getIntExtra("fsr_mode", 0) : prefs.getInt(Launcher.PREF_FSR, 0);
        nativeSetenv("HP_RE2_FSR", fsr >= 0 && fsr <= 4 ? String.valueOf(fsr) : "");
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        /* Most 120 Hz OLED panels reject 30 Hz and fall back to 120 Hz; request 60 Hz (exact 2x divider) for 30 FPS. */
        lp.preferredRefreshRate = fpsCap == 40 ? 120f : fpsCap == 45 ? 90f : 60f;
        getWindow().setAttributes(lp);

        /* Vulkan driver selection (Auto / Bundled Turnip / System / Custom .zip/.so) */
        File vkTmp = new File(getCacheDir(), "adrenotools");
        vkTmp.mkdirs();
        nativeSetenv("RE2_VK_TEMP_DIR", vkTmp.getAbsolutePath());
        File mesaCache = new File(getCacheDir(), "mesa_cache");
        mesaCache.mkdirs();
        nativeSetenv("RE2_MESA_CACHE_DIR", mesaCache.getAbsolutePath());
        String vkMode = (in != null && in.hasExtra("vk_driver")) ? in.getStringExtra("vk_driver") : null;
        if ("custom".equals(vkMode)) {
            nativeSetenv("RE2_VK_DRIVER", "custom");
            nativeSetenv("RE2_VK_DRIVER_DIR", in.getStringExtra("vk_dir"));
            nativeSetenv("RE2_VK_DRIVER_LIB", in.getStringExtra("vk_lib"));
            nativeSetenv("RE2_VK_DRIVER_NAME", in.getStringExtra("vk_name"));
        } else if (vkMode != null) {
            nativeSetenv("RE2_VK_DRIVER", vkMode);
        } else {
            VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, prefs);
            if (cd != null) {
                nativeSetenv("RE2_VK_DRIVER", "custom");
                nativeSetenv("RE2_VK_DRIVER_DIR", cd.dirPath);
                nativeSetenv("RE2_VK_DRIVER_LIB", cd.libName);
                nativeSetenv("RE2_VK_DRIVER_NAME", cd.name);
            } else {
                nativeSetenv("RE2_VK_DRIVER", prefs.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"));
            }
        }

        /* Internal render resolution scaling (preserving exact device aspect ratio) */
        String resMode = (in != null && in.hasExtra("res_mode")) ? in.getStringExtra("res_mode") : prefs.getString(Launcher.PREF_RES, "720");
        if (!"native".equals(resMode)) {
            int maxW = "540".equals(resMode) ? 960 : "900".equals(resMode) ? 1600 : "1080".equals(resMode) ? 1920 : 1280;
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int w = Math.max(dm.widthPixels, dm.heightPixels), h = Math.min(dm.widthPixels, dm.heightPixels);
            if (w > maxW) {
                int sw = maxW, sh = Math.round((float) h * maxW / w / 16f) * 16;
                Log.i("RE2Recomp", "render surface " + sw + "x" + sh + " (display " + w + "x" + h + ")");
                mSurface.setLayoutParams(new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                mSurface.getHolder().setFixedSize(sw, sh);
                nativeSetenv("W64_RENDER_SIZE", sw + "x" + sh);
            }
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int kc = event.getKeyCode();
        if (kc == KeyEvent.KEYCODE_F8 && mSurface != null && padView != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (mSurface.hasPointerCapture()) { hardwareMouseButtons = 0; publishMouseButtons(); mSurface.releasePointerCapture(); }
                else { mSurface.requestFocus(); mSurface.requestPointerCapture(); }
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) nativeKey(0x1B /* VK_ESCAPE */, true);
            else if (event.getAction() == KeyEvent.ACTION_UP) nativeKey(0x1B /* VK_ESCAPE */, false);
            return true;
        }
        if ("auto".equals(touchMode) && padView != null && event.getDeviceId() > 0
                && kc != KeyEvent.KEYCODE_VOLUME_UP && kc != KeyEvent.KEYCODE_VOLUME_DOWN && kc != KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (PadView.isRealGamepad(event.getDevice())) {
                padView.hideForGamepad();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && routeMouse(event, false)) return true;
        if ("auto".equals(touchMode) && padView != null && event.getDeviceId() > 0
                && (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && PadView.isRealGamepad(event.getDevice())) {
            padView.hideForGamepad();
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override protected void onPause() {
        releaseInput();
        super.onPause();
    }

    @Override protected void onDestroy() {
        bootHandler.removeCallbacks(bootPoll);
        bootHandler.removeCallbacks(fpsPoll);
        releaseInput();
        super.onDestroy();
        /* Clean native process teardown so relaunch never hits SDL single-window state */
        Process.killProcess(Process.myPid());
    }
}
