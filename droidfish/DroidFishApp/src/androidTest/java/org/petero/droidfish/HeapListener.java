package org.petero.droidfish;

import android.os.Bundle;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.runner.Description;
import org.junit.runner.notification.RunListener;

/** Opt-in for the Android 5 comparison. Sample the Java heap without requesting GC. */
public final class HeapListener extends RunListener {
    @Override public void testStarted(Description test) {
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        Bundle sample = new Bundle();
        sample.putString("heapBytes", test.getClassName() + "#" + test.getMethodName() + " " + used);
        InstrumentationRegistry.getInstrumentation().sendStatus(2, sample);
    }
}
