package ch.plum.re2recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

/**
 * Resident Evil 2 touch gamepad overlay driving XInput pad 0 + right-side drag look (Re2Activity.native*).
 * Includes D-Pad quick-weapon shortcuts (Up/Down/Left/Right), Aim (LT), Fire (RT), Reload (X),
 * Inventory (Y), Interact (A), Cancel/Quick-Turn (B), Run (LB), Sub-Weapon (RB), Map (Back), Pause (Start).
 */
public class PadView extends View {
    static final int DPAD_UP = 0x1, DPAD_DOWN = 0x2, DPAD_LEFT = 0x4, DPAD_RIGHT = 0x8;
    static final int START = 0x10, BACK = 0x20, LS = 0x40, RS = 0x80, LB = 0x100, RB = 0x200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 1 << 16, RT = 1 << 17;

    private static final class Btn {
        final String label; final int bits; final RectF r = new RectF(); final boolean round;
        Btn(String label, int bits, boolean round) { this.label = label; this.bits = bits; this.round = round; }
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Btn[] btns = {
        new Btn("A", A, true), new Btn("B", B, true), new Btn("X", X, true), new Btn("Y", Y, true),
        new Btn("LB", LB, false), new Btn("RB", RB, false), new Btn("LT", LT, false), new Btn("RT", RT, false),
        new Btn(getContext().getString(R.string.pad_map), BACK, false), new Btn(getContext().getString(R.string.pad_start), START, false),
        new Btn("LS", LS, true), new Btn("RS", RS, true),
        new Btn("↑", DPAD_UP, false), new Btn("↓", DPAD_DOWN, false),
        new Btn("←", DPAD_LEFT, false), new Btn("→", DPAD_RIGHT, false),
    };
    private final RectF toggle = new RectF();
    private boolean shown;
    private final boolean keyboardMode;
    private int lookOwner = -1;
    private int lastButtons = -1, lastLx, lastLy, lastRx, lastRy;
    private final boolean[] sentKeys = new boolean[256];
    private final boolean[] wantedKeys = new boolean[256];
    private static final int[] KEYBOARD_KEYS = {'F','Q','R',9,16,32,0,0,'M',27,'C','G','1','2','3','4'};
    private static final int[] KEYBOARD_LABELS = {R.string.hud_interact,R.string.hud_turn,R.string.hud_reload,R.string.hud_inventory,R.string.hud_run,R.string.hud_subweapon,R.string.hud_aim,R.string.hud_fire,R.string.pad_map,R.string.pad_start,R.string.hud_crouch,R.string.hud_grenade,R.string.hud_slot1,R.string.hud_slot2,R.string.hud_slot3,R.string.hud_slot4};
    private float lookX, lookY;
    static final float LOOK_GAIN = 1.0f;
    private final SparseArray<Integer> owner = new SparseArray<>();
    private float stickCx, stickCy, stickR, rStickCx, rStickCy, rStickR, lx, ly, rx, ry, rsX0, rsY0;
    private long rsT0;
    private boolean rsMoved;
    private int held;

    static boolean isRealGamepad(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        int src = d.getSources();
        boolean hasPad = (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
        if (!hasPad) return false;
        String name = d.getName();
        if (name != null) {
            String lo = name.toLowerCase(java.util.Locale.ROOT);
            if (lo.contains("uinput-fpc") || lo.contains("fingerprint") || lo.contains("fpc")
                    || lo.contains("goodix") || lo.contains("gpio-keys") || lo.contains("touchscreen")
                    || lo.contains("synaptics") || lo.contains("focaltech") || lo.contains("atmel")
                    || lo.contains("elan") || lo.contains("sensor") || lo.contains("virtual")
                    || lo.contains("qwerty")) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasHardwareGamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            if (isRealGamepad(InputDevice.getDevice(id))) return true;
        }
        return false;
    }

    public void hideForGamepad() {
        if (shown) {
            shown = false;
            release();
            invalidate();
        }
    }

    static final String POSITION_KEY = "shoulder_positions";
    private static final int FIRST = 0, END = 16;
    private static int layoutIndex(int i) { return i >= 4 && i < 8 ? i - 4 : i < 4 ? i + 4 : i; }
    private final ShoulderLayout layout;
    private final boolean editing;
    private final RectF original = new RectF();
    private int dragging = -1, selected = 6; // LT
    private Runnable selectionChanged;
    void onSelectionChanged(Runnable callback) {
        selectionChanged = callback;
        callback.run();
    }

    String selectionLabel() { return btns[selected].label; }
    int sizePercent() { return layout.percent(layoutIndex(selected)); }

    boolean resize(int delta) {
        int next = sizePercent() + delta;
        if (dragging >= 0 || next < ShoulderLayout.MIN || next > ShoulderLayout.MAX) return false;
        RectF r = btns[selected].r;
        original.set(r);
        scale(r, (float)next / sizePercent());
        if (blocked(r)) {
            r.set(original);
            return false;
        }
        layout.setSize(layoutIndex(selected), next);
        rememberCenter(selected);
        selectionChanged.run();
        invalidate();
        return true;
    }

    private void rememberCenter(int i) {
        int k = ShoulderLayout.center(layoutIndex(i));
        layout.values[k] = btns[i].r.centerX() / getWidth();
        layout.values[k+1] = btns[i].r.centerY() / getHeight();
    }

    private void scale(RectF r, float ratio) {
        float x = r.centerX(), y = r.centerY();
        float w = r.width() * ratio, h = r.height() * ratio;
        r.set(0, 0, w, h);
        place(r, x, y);
    }
    private float dx, dy;

    static float[] loadPositions(SharedPreferences prefs) {
        float[] result = new float[ShoulderLayout.COUNT];
        for (int i = 0; i < result.length; i++)
            result[i] = prefs.getFloat(POSITION_KEY + i, -1f);
        return result;
    }

    void savePositions(SharedPreferences prefs) {
        SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < layout.values.length; i++) {
            if (layout.values[i] < 0) editor.remove(POSITION_KEY + i);
            else editor.putFloat(POSITION_KEY + i, layout.values[i]);
        }
        editor.apply();
    }

    void resetPositions() {
        layout.reset();
        layoutButtons(getWidth(), getHeight());
        selectionChanged.run();
        invalidate();
    }

    PadView(Context c, String touchMode, float[] positions, boolean editing) {
        super(c);
        layout = new ShoulderLayout(positions);
        this.editing = editing;
        keyboardMode = "keyboard".equals(touchMode);
        if (keyboardMode || "on".equals(touchMode)) shown = true;
        else if ("off".equals(touchMode)) shown = false;
        else shown = !hasHardwareGamepad();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3f);
        stroke.setColor(Color.argb(170, 255, 255, 255));
        text.setColor(Color.argb(225, 255, 255, 255));
        text.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutButtons(w, h);
    }

    private void layoutButtons(int w, int h) {
        dragging = -1;
        float u = Math.min(w, h) / 12f;
        stickR = u * 1.55f; stickCx = u * 2.3f; stickCy = h - u * 2.5f;
        float cx = w - u * 2.5f, cy = h - u * 2.7f, b = u * 0.72f, d = u * 1.22f;
        btns[0].r.set(cx - b, cy + d - b, cx + b, cy + d + b);   // A bottom
        btns[1].r.set(cx + d - b, cy - b, cx + d + b, cy + b);   // B right
        btns[2].r.set(cx - d - b, cy - b, cx - d + b, cy + b);   // X left
        btns[3].r.set(cx - b, cy - d - b, cx + b, cy - d + b);   // Y top
        float sw = u * 2.1f, sh = u * 0.9f;
        btns[4].r.set(u * 0.5f, h - u * 6.4f, u * 0.5f + sw, h - u * 6.4f + sh);         // LB
        btns[6].r.set(u * 0.5f, h - u * 7.6f, u * 0.5f + sw, h - u * 7.6f + sh);         // LT (Aim)
        btns[5].r.set(w - u * 0.5f - sw, h - u * 6.4f, w - u * 0.5f, h - u * 6.4f + sh); // RB
        btns[7].r.set(w - u * 0.5f - sw, h - u * 7.6f, w - u * 0.5f, h - u * 7.6f + sh); // RT (Fire)
        btns[8].r.set(w / 2f - u * 2.5f, u * 0.4f, w / 2f - u * 0.35f, u * 1.2f);        // Back (Map)
        btns[9].r.set(w / 2f + u * 0.35f, u * 0.4f, w / 2f + u * 2.5f, u * 1.2f);        // Start
        float sb = u * 0.52f;
        btns[10].r.set(stickCx + stickR * 1.25f - sb, stickCy + stickR * 0.85f - sb, stickCx + stickR * 1.25f + sb, stickCy + stickR * 0.85f + sb);
        /* Dedicated Right Analog Stick (camera look) between D-Pad and face buttons */
        rStickR = u * 1.35f;
        rStickCx = w - u * 6.3f;
        rStickCy = h - u * 2.5f;
        btns[11].r.set(rStickCx - rStickR * 1.25f - sb, rStickCy + rStickR * 0.85f - sb, rStickCx - rStickR * 1.25f + sb, rStickCy + rStickR * 0.85f + sb);
        /* D-Pad (RE2 Quick Weapon Slots) positioned cleanly right of the left stick */
        float dcx = stickCx + u * 3.1f, dcy = h - u * 4.4f, db = u * 0.48f, dd = u * 1.06f;
        btns[12].r.set(dcx - db, dcy - dd - db, dcx + db, dcy - dd + db); // Up
        btns[13].r.set(dcx - db, dcy + dd - db, dcx + db, dcy + dd + db); // Down
        btns[14].r.set(dcx - dd - db, dcy - db, dcx - dd + db, dcy + db); // Left
        btns[15].r.set(dcx + dd - db, dcy - db, dcx + dd + db, dcy + db); // Right
        toggle.set(w - u * 2.0f, u * 0.4f, w - u * 0.4f, u * 1.2f);
        text.setTextSize(u * 0.42f);
        for (int i = FIRST; i < END; i++) {
            int k = ShoulderLayout.center(layoutIndex(i));
            if (layout.percent(layoutIndex(i)) != 100) scale(btns[i].r, layout.percent(layoutIndex(i)) / 100f);
            if (layout.values[k] >= 0 && layout.values[k + 1] >= 0)
                place(btns[i].r, layout.values[k] * w, layout.values[k + 1] * h);
        }
    }

    private void place(RectF r, float x, float y) {
        float pad = r.height() * 0.15f;
        r.offsetTo(Math.max(pad, Math.min(getWidth() - r.width() - pad, x - r.width()/2)),
                   Math.max(pad, Math.min(getHeight() - r.height() - pad, y - r.height()/2)));
    }

    private boolean blocked(RectF r) {
        RectF area = r;
        if (RectF.intersects(area, toggle)) return true;
        for (int i = 0; i < btns.length; i++)
            if (btns[i].r != r && RectF.intersects(area, hitArea(i))) return true;
        return nearStick(area, stickCx, stickCy, stickR * 1.45f)
                || nearStick(area, rStickCx, rStickCy, rStickR * 1.38f);
    }

    private static boolean nearStick(RectF r, float x, float y, float radius) {
        return Math.hypot(x - Math.max(r.left, Math.min(r.right, x)),
                          y - Math.max(r.top, Math.min(r.bottom, y))) < radius;
    }

    private boolean editTouch(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            for (int i = FIRST; i < END; i++) {
                RectF r = btns[i].r;
                if (!r.contains(e.getX(), e.getY())) continue;
                selected = dragging = i;
                selectionChanged.run();
                original.set(r);
                dx = r.centerX() - e.getX();
                dy = r.centerY() - e.getY();
                break;
            }
        } else if (dragging >= 0) {
            RectF r = btns[dragging].r;
            if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)
                place(r, e.getX() + dx, e.getY() + dy);
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                r.set(original);
                dragging = -1;
            } else if (action == MotionEvent.ACTION_UP) {
                if (blocked(r)) r.set(original);
                else rememberCenter(dragging);
                dragging = -1;
            }
        }
        invalidate();
        return true;
    }

    @Override protected void onDraw(Canvas cv) {
        fill.setColor(Color.argb(95, 0, 0, 0));
        cv.drawRoundRect(toggle, 12, 12, fill);
        cv.drawRoundRect(toggle, 12, 12, stroke);
        cv.drawText(getContext().getString(shown ? R.string.pad_hide : R.string.pad_show), toggle.centerX(), toggle.centerY() + text.getTextSize() / 3, text);
        if (!shown) return;
        fill.setColor(Color.argb(58, 255, 255, 255));
        cv.drawCircle(stickCx, stickCy, stickR, fill);
        cv.drawCircle(stickCx, stickCy, stickR, stroke);
        fill.setColor(Color.argb(145, 255, 255, 255));
        cv.drawCircle(stickCx + lx * stickR, stickCy - ly * stickR, stickR * 0.4f, fill);
        /* Keyboard HUD leaves the right-side view clear for drag-to-look. */
        if (!keyboardMode) {
        fill.setColor(Color.argb(58, 255, 255, 255));
        cv.drawCircle(rStickCx, rStickCy, rStickR, fill);
        cv.drawCircle(rStickCx, rStickCy, rStickR, stroke);
        fill.setColor(Color.argb(145, 255, 255, 255));
        cv.drawCircle(rStickCx + rx * rStickR, rStickCy - ry * rStickR, rStickR * 0.4f, fill);
        }
        for (int bi = 0; bi < btns.length; bi++) {
            Btn b = btns[bi];
            String label = keyboardMode ? getContext().getString(KEYBOARD_LABELS[bi]) : b.label;
            if (editing) {
                boolean active = btns[selected] == b;
                fill.setColor(active && blocked(b.r) ? 0xffac3036 : active ? 0xff117268 : 0xff23564f);
                stroke.setColor(active ? 0xffffffff : 0xff79e5ce);
                cv.drawRoundRect(b.r, 14, 14, fill);
                cv.drawRoundRect(b.r, 14, 14, stroke);
                stroke.setColor(Color.argb(170, 255, 255, 255));
                cv.drawText(label, b.r.centerX(), b.r.centerY() + text.getTextSize() / 3, text);
                continue;
            }
            boolean down = (held & b.bits) != 0;
            fill.setColor(down ? Color.argb(175, 218, 56, 58) : Color.argb(75, 0, 0, 0));
            if (b.round) { cv.drawOval(b.r, fill); cv.drawOval(b.r, stroke); }
            else { cv.drawRoundRect(b.r, 14, 14, fill); cv.drawRoundRect(b.r, 14, 14, stroke); }
            cv.drawText(label, b.r.centerX(), b.r.centerY() + text.getTextSize() / 3, text);
        }
    }

    private RectF hitArea(int i) {
        RectF r = btns[i].r;
        if (i >= 4 && i < 8) return r;
        RectF padded = new RectF(r);
        padded.inset(-r.width() * .14f, -r.height() * .14f);
        return padded;
    }

    private int hit(float x, float y) {
        if (toggle.contains(x, y)) return -3;
        if (!shown) return -2;
        float dx = x - stickCx, dy = y - stickCy;
        if (dx * dx + dy * dy < stickR * stickR * 2.1f) return -1;
        float rdx = x - rStickCx, rdy = y - rStickCy;
        if (!keyboardMode && rdx * rdx + rdy * rdy < rStickR * rStickR * 1.9f) return -4;
        for (int i = 0; i < btns.length; i++) {
            if (hitArea(i).contains(x, y)) return i;
        }
        return -2;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (editing) return editTouch(e);
        if ((e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE) return false;
        int a = e.getActionMasked(), idx = e.getActionIndex(), id = e.getPointerId(idx);
        switch (a) {
        case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN: {
            int h = hit(e.getX(idx), e.getY(idx));
            if (h == -3) { shown = !shown; release(); invalidate(); return true; }
            if (h == -2 && lookOwner != -1) return true;
            if (h == -1 || h == -4) for (int j = 0; j < owner.size(); j++) if (owner.valueAt(j) == h) return true;
            owner.put(id, h);
            if (h == -2) { lookOwner = id; }
            if (h == -2) { rsX0 = lookX = e.getX(idx); rsY0 = lookY = e.getY(idx); rsT0 = e.getEventTime(); rsMoved = false; }
            if (h >= 0) { held |= btns[h].bits; send(); }
            move(e);
            return true;
        }
        case MotionEvent.ACTION_MOVE:
            move(e);
            return true;
        case MotionEvent.ACTION_CANCEL: { release(); return true; }
        case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: {
            Integer h = owner.get(id);
            owner.remove(id);
            if (a == MotionEvent.ACTION_CANCEL || a == MotionEvent.ACTION_UP) owner.clear();
            if (h != null) {
                if (h == -1) { lx = 0; ly = 0; }
                if (h == -4) { rx = 0; ry = 0; }
                if (h == -2) {
                    lookOwner = -1;
                    if (!rsMoved && e.getEventTime() - rsT0 < 300)
                        Re2Activity.nativeTap(e.getX(idx) / getWidth(), e.getY(idx) / getHeight());
                }
                if (h >= 0) {
                    held = 0;
                    for (int j = 0; j < owner.size(); j++) if (owner.valueAt(j) >= 0) held |= btns[owner.valueAt(j)].bits;
                }
            }
            if (owner.size() == 0) { held = 0; lx = ly = rx = ry = 0; lookOwner = -1; }
            send();
            return true;
        }
        }
        return true;
    }

    private void move(MotionEvent e) {
        boolean padChanged = false;
        for (int i = 0; i < e.getPointerCount(); i++) {
            Integer h = owner.get(e.getPointerId(i));
            if (h == null) continue;
            float x = e.getX(i), y = e.getY(i);
            if (h == -1) {
                float dx = (x - stickCx) / stickR, dy = (y - stickCy) / stickR, m = (float) Math.hypot(dx, dy);
                if (m < .12f) { dx = dy = 0; }
                else if (m > 1) { dx /= m; dy /= m; }
                if (dx != lx || -dy != ly) { lx = dx; ly = -dy; padChanged = true; }
            } else if (h == -4) {
                float dx = (x - rStickCx) / rStickR, dy = (y - rStickCy) / rStickR, m = (float) Math.hypot(dx, dy);
                if (m > 1) { dx /= m; dy /= m; }
                if (dx != rx || -dy != ry) { rx = dx; ry = -dy; padChanged = true; }
            } else if (h == -2) {
                if (Math.hypot(x - rsX0, y - rsY0) > Math.max(stickR * 0.15f, 12f)) rsMoved = true;
                if (rsMoved) Re2Activity.nativeLook((x - lookX) * LOOK_GAIN / getWidth(), (y - lookY) * LOOK_GAIN / getHeight());
                lookX = x; lookY = y;
            }
        }
        if (padChanged) send();
    }

    void release() { owner.clear(); lookOwner = -1; held = 0; lx = ly = rx = ry = 0; send(); }

    private void send() {
        if (keyboardMode) {
            java.util.Arrays.fill(wantedKeys, false);
            wantedKeys['W'] = ly > .25f; wantedKeys['S'] = ly < -.25f;
            wantedKeys['A'] = lx < -.25f; wantedKeys['D'] = lx > .25f;
            for (int i = 0; i < btns.length; i++) {
                int k = KEYBOARD_KEYS[i];
                if (k != 0 && (held & btns[i].bits) != 0) wantedKeys[k] = true;
            }
            for (int k = 0; k < wantedKeys.length; k++) {
                if (wantedKeys[k] != sentKeys[k]) {
                    Re2Activity.nativeKey(k, wantedKeys[k]);
                    sentKeys[k] = wantedKeys[k];
                }
            }
            ((Re2Activity)getContext()).setTouchMouseButtons(((held & RT) != 0 ? 1 : 0) | ((held & LT) != 0 ? 2 : 0));
        } else {
            int ax = (int)(lx * 32767), ay = (int)(ly * 32767), bx = (int)(rx * 32767), by = (int)(ry * 32767);
            if (held != lastButtons || ax != lastLx || ay != lastLy || bx != lastRx || by != lastRy) {
                Re2Activity.nativeSetPad(held & 0xFFFF, (held & LT) != 0 ? 255 : 0, (held & RT) != 0 ? 255 : 0, ax, ay, bx, by);
                lastButtons = held; lastLx = ax; lastLy = ay; lastRx = bx; lastRy = by;
            }
        }
        invalidate();
    }
}
