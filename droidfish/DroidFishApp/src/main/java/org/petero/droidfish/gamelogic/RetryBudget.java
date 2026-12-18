/*
    DroidFish - An Android chess program.
    Copyright (C) 2026  DroidFish fork contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package org.petero.droidfish.gamelogic;

import java.util.ArrayDeque;

/** Limits automatic retries: at most maxRetries per windowMs, with
 *  exponential backoff (baseDelayMs, 2*baseDelayMs, 4*baseDelayMs, ...). */
final class RetryBudget {
    private final int maxRetries;
    private final long windowMs;
    private final long baseDelayMs;
    private final ArrayDeque<Long> recent = new ArrayDeque<>();

    RetryBudget(int maxRetries, long windowMs, long baseDelayMs) {
        this.maxRetries = maxRetries;
        this.windowMs = windowMs;
        this.baseDelayMs = baseDelayMs;
    }

    static final class Attempt {
        final int number;
        final long delayMs;

        private Attempt(int number, long delayMs) {
            this.number = number;
            this.delayMs = delayMs;
        }
    }

    private Attempt pending;

    /** Only a retry that actually starts counts against the rolling limit. */
    synchronized Attempt schedule(long now) {
        while (!recent.isEmpty() && now - recent.peekFirst() > windowMs)
            recent.pollFirst();
        int n = recent.size();
        pending = n < maxRetries ? new Attempt(n + 1, baseDelayMs << n) : null;
        return pending;
    }

    synchronized boolean start(Attempt attempt, long now) {
        if (attempt == null || attempt != pending)
            return false;
        pending = null;
        recent.addLast(now);
        return true;
    }

    synchronized void cancel() {
        pending = null;
    }
}
