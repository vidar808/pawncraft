/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.petero.droidfish.view;

import android.view.View;
import android.view.ViewTreeObserver;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static java.util.Arrays.asList;
import static java.util.Collections.singletonList;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Drive the view queue explicitly, including the order seen during animated rotation. */
public class ExplorationRestoreTest {
    private final View host = mock(View.class);
    private final List<Runnable> queue = new ArrayList<>();
    private final List<String> restored = new ArrayList<>();
    private final ExplorationRestore<String> restore = new ExplorationRestore<>(host, this::applyFocus);
    private boolean reportFocus;

    private void applyFocus(String target) {
        restored.add(target);
        if (reportFocus) restore.focusAssigned(false);  // Synchronous provider event.
    }

    @Before public void visibleBoard() {
        when(host.hasWindowFocus()).thenReturn(true);
        when(host.getRootView()).thenReturn(host);
        when(host.isShown()).thenReturn(true);
        when(host.isLaidOut()).thenReturn(true);
        when(host.postDelayed(any(), anyLong())).thenAnswer(call -> queue.add(call.getArgument(0)));
        when(host.removeCallbacks(any())).thenAnswer(call -> queue.remove((Runnable)call.getArgument(0)));
    }

    private void runScheduledRestore() {
        assertTrue(queue.remove(restore));
        restore.run();
    }

    @Test public void requestedLayoutDefersRestoreEvenOnAPreviouslyLaidOutBoard() {
        ViewTreeObserver observer = mock(ViewTreeObserver.class);
        when(host.getViewTreeObserver()).thenReturn(observer);
        when(observer.isAlive()).thenReturn(true);
        when(host.isLayoutRequested()).thenReturn(true);

        restore.schedule("e2", true);
        restore.focusAssigned(true);  // A default target before the replacement layout.
        assertFalse(queue.contains(restore));
        ArgumentCaptor<ViewTreeObserver.OnPreDrawListener> draw =
                ArgumentCaptor.forClass(ViewTreeObserver.OnPreDrawListener.class);
        verify(observer).addOnPreDrawListener(draw.capture());

        when(host.isLayoutRequested()).thenReturn(false);
        draw.getValue().onPreDraw();
        verify(observer).removeOnPreDrawListener(draw.getValue());
        runScheduledRestore();
        assertEquals(singletonList("e2"), restored);
        assertTrue(queue.isEmpty());
    }

    @Test public void rotationCanLoseWindowBeforeFirstRestore() {
        restore.schedule("e2", true);
        restore.windowFocusChanged(false);
        assertFalse(queue.contains(restore));
        assertEquals("e2", restore.pending());
        restore.windowFocusChanged(true);
        runScheduledRestore();
        assertEquals(singletonList("e2"), restored);
        assertTrue(queue.isEmpty());
        assertNull(restore.pending());
    }

    @Test public void slowWindowReturnGetsItsOwnResponseTime() {
        restore.schedule("e2", true);
        restore.windowFocusChanged(false);
        assertEquals(1, queue.size());
        Runnable expiry = queue.get(0);
        // A 2.6 second window callback delay exhausted the original timeout.
        verify(host).postDelayed(same(expiry), longThat(ms -> ms > 2600));
        clearInvocations(host);
        restore.windowFocusChanged(true);
        verify(host).removeCallbacks(expiry);
        verify(host).postDelayed(same(expiry), longThat(ms -> ms > 0 && ms < 2600));
        runScheduledRestore();
        assertEquals(singletonList("e2"), restored);
        assertTrue(queue.isEmpty());
    }

    @Test public void automaticWindowTargetsProduceOnlyOneRestore() {
        restore.schedule("c6", true);
        restore.focusAssigned(true);  // First square.
        restore.focusAssigned(true);  // Clock that opened the menu.
        runScheduledRestore();
        assertEquals(singletonList("c6"), restored);
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
    }

    @Test public void lateWindowLossClearsAnEarlyFallbackAndAllowsOneFinalRestore() {
        reportFocus = true;
        restore.schedule("c6", true);
        runScheduledRestore();
        assertNull(restore.pending());
        assertEquals(1, queue.size());
        restore.windowFocusChanged(true);  // Duplicate gain must not replay.
        assertFalse(queue.contains(restore));
        restore.windowFocusChanged(false);
        assertEquals("c6", restore.pending());
        restore.windowFocusChanged(true);
        restore.focusAssigned(true);       // TalkBack picked a8.
        runScheduledRestore();
        assertEquals(asList("c6", "c6"), restored);
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
    }

    @Test public void newFocusOrInputAfterFallbackPreventsReplay() {
        reportFocus = true;
        for (boolean initial : new boolean[]{true, false}) {
            restore.schedule("c6", true);
            runScheduledRestore();
            restore.focusAssigned(initial);
            restore.windowFocusChanged(false);
            restore.windowFocusChanged(true);
            assertTrue(queue.isEmpty());
        }
        restore.schedule("e2", true);
        runScheduledRestore();
        restore.cancel();
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
    }

    @Test public void fallbackWithoutWindowLossKeepsOnlyTheOriginalExpiry() {
        reportFocus = true;
        restore.schedule("e2", true);
        Runnable expiry = queue.get(0);
        runScheduledRestore();
        assertEquals(singletonList(expiry), queue);
        expiry.run();
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
        assertEquals(singletonList("e2"), restored);
    }

    @Test public void newTargetDuringWindowReturnSupersedesTheEarlyRestore() {
        reportFocus = true;
        restore.schedule("c6", true);
        restore.focusAssigned(true);
        runScheduledRestore();
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        restore.focusAssigned(true);
        restore.focusAssigned(false);  // A newer e4 choice before the quiet period ends.
        assertNull(restore.pending());
        assertTrue(queue.isEmpty());
        assertEquals(singletonList("c6"), restored);
    }

    @Test public void unconfirmedFallbackCannotReplayAfterDelayedProviderEvent() {
        restore.schedule("c6", true);
        runScheduledRestore();
        assertTrue(queue.isEmpty());
        restore.focusAssigned(false);
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
        assertEquals(singletonList("c6"), restored);
    }

    @Test public void newerInputOrExpiryPreventsLateRestore() {
        restore.schedule("e2", true);
        restore.windowFocusChanged(false);
        restore.cancel();
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());

        restore.schedule("c6", true);
        restore.windowFocusChanged(false);
        assertEquals(1, queue.size());
        queue.get(0).run();
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
        assertTrue(restored.isEmpty());
    }

    @Test public void anotherTargetWinsAndIsNotReplacedOnTheNextRotation() {
        restore.schedule("e2", true);
        restore.focusAssigned(true);
        restore.focusAssigned(false);
        assertNull(restore.pending());
        restore.windowFocusChanged(false);
        restore.windowFocusChanged(true);
        assertTrue(queue.isEmpty());
        assertTrue(restored.isEmpty());
    }

    @Test public void redrawSupersedesRotationAndDoesNotReplay() {
        restore.schedule("c6", false);
        restore.windowFocusChanged(false);
        assertTrue(queue.isEmpty());
        restore.schedule("c6", true);
        restore.schedule("e5", false);
        runScheduledRestore();
        assertEquals(singletonList("e5"), restored);
        assertTrue(queue.isEmpty());
        when(host.isShown()).thenReturn(false);
        restore.schedule("c6", false);
        runScheduledRestore();
        assertEquals(singletonList("e5"), restored);
    }
}
