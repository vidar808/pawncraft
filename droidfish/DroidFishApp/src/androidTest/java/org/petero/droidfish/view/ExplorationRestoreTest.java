/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.petero.droidfish.view;

import android.content.Context;
import android.view.View;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/** Exercise both orders of window focus and layout without sleeping on the UI thread. */
public class ExplorationRestoreTest {
    private static final class Host extends View {
        boolean focused;
        final Map<Runnable, Long> callbacks = new HashMap<>();

        Host(Context context) { super(context); }
        @Override public boolean hasWindowFocus() { return focused; }
        @Override public boolean isShown() { return true; }
        @Override public boolean postDelayed(Runnable action, long delay) {
            callbacks.put(action, delay);
            return true;
        }
        @Override public boolean removeCallbacks(Runnable action) {
            return callbacks.remove(action) != null;
        }

        void firstFrame() {
            layout(0, 0, 640, 640);
            getViewTreeObserver().dispatchOnPreDraw();
        }
    }

    @Test public void fallbackRequiresFirstFrameAndWindowFocus() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            for (boolean inherited : new boolean[]{true, false}) {
                Host host = new Host(instrumentation.getTargetContext());
                host.focused = inherited;
                int[] restored = {-1};
                ExplorationRestore<Integer> restore = new ExplorationRestore<>(host, id -> restored[0] = id);
                restore.schedule(12, true);
                assertFalse("Fallback started before layout", host.callbacks.containsKey(restore));
                assertEquals("Only expiry should be scheduled", 1, host.callbacks.size());
                host.firstFrame();
                if (!inherited) {
                    assertFalse(host.callbacks.containsKey(restore));
                    host.focused = true;
                    restore.windowFocusChanged(true);
                }
                long fallback = host.callbacks.get(restore);
                restore.focusAssigned(true); // Service chose the first cell.
                assertTrue(host.callbacks.get(restore) < fallback);
                assertEquals(-1, restored[0]);
                host.callbacks.remove(restore);
                restore.run();
                assertEquals(12, restored[0]);
                assertTrue(host.callbacks.isEmpty());
            }

            Host host = new Host(instrumentation.getTargetContext());
            host.focused = true;
            ExplorationRestore<Integer> restore = new ExplorationRestore<>(host, id -> fail());
            restore.schedule(12, true);
            restore.focusAssigned(false); // A newer target won before the first draw.
            host.firstFrame();
            assertTrue(host.callbacks.isEmpty());
        });
    }
}
