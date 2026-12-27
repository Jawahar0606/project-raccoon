package ch.plum.re2recomp;

import java.util.Arrays;

public final class HudLayoutSmoke {
    public static void main(String[] args) {
        float[] old = new float[12];
        Arrays.fill(old, -1f);
        old[0] = .2f;
        old[8] = 125;
        ShoulderLayout layout = new ShoulderLayout(old);
        if (layout.values[0] != .2f || layout.percent(0) != 125)
            throw new AssertionError("Shoulder migration");
        boolean[] used = new boolean[ShoulderLayout.COUNT];
        for (int i = 0; i < 16; i++) {
            int c = ShoulderLayout.center(i), z = ShoulderLayout.size(i);
            for (int slot : new int[]{c, c + 1, z}) {
                if (used[slot]) throw new AssertionError("Layout slot overlap");
                used[slot] = true;
            }
            layout.setSize(i, 80 + i);
            if (layout.percent(i) != 80 + i) throw new AssertionError("Size storage");
        }
        ShoulderLayout copy = new ShoulderLayout(layout.values);
        for (int i = 0; i < 16; i++) if (copy.percent(i) != 80 + i) throw new AssertionError("Reload");
        copy.reset();
        for (int i = 0; i < 16; i++) if (copy.percent(i) != 100) throw new AssertionError("Reset");
        System.out.println("HUD layout smoke test passed");
    }
}
