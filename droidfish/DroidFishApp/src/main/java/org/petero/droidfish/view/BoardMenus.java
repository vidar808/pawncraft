/*
    DroidFish - An Android chess program.
    Copyright (C) 2011  Peter Österlund, peterosterlund2@gmail.com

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

package org.petero.droidfish.view;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.TextView;

import androidx.drawerlayout.widget.DrawerLayout;

import org.petero.droidfish.R;

/** Give a menu its own trigger, even when activation has no touch coordinates. */
public final class BoardMenus extends DrawerLayout.SimpleDrawerListener {
    private final DrawerLayout drawers;
    private View opener;

    public BoardMenus(DrawerLayout drawers) {
        this.drawers = drawers;
        drawers.addDrawerListener(this);
    }

    // Android also prepares the options menu when looking up modified keys
    // such as Shift+Tab. Only an actual Menu press opens the main drawer.
    public static boolean handleMenuKey(DrawerLayout drawers, KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_MENU) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            // Unlike an arrow key, Menu can leave the window in touch mode.
            // Leave touch mode before transferring focus into the list.
            if (drawers.isInTouchMode()) {
                View current = drawers.findFocus();
                (current != null ? current : drawers).requestFocusFromTouch();
            }
            open(drawers, Gravity.LEFT);
        }
        return true;
    }

    private static void open(DrawerLayout drawers, int side) {
        // Menu can be pressed while Game actions is open. Finish closing
        // that drawer first so its original trigger gets focus back.
        int other = side == Gravity.LEFT ? Gravity.RIGHT : Gravity.LEFT;
        if (drawers.isDrawerVisible(other))
            drawers.closeDrawer(other, false);

        // Moving a drawer off screen does not stop its pending slide.
        // Retarget the animation even before its first visible frame.
        if (!drawers.isDrawerVisible(side))
            drawers.closeDrawers();

        boolean touch = drawers.isInTouchMode();
        // The next key can arrive before the first animation frame and
        // otherwise moves the board cursor underneath the sliding drawer.
        drawers.openDrawer(side, touch);
        if (!touch) {
            // For a non-animated open, DrawerLayout calls onDrawerOpened
            // before making the list visible. It can accept focus now.
            View list = drawers.findViewById(side == Gravity.LEFT ? R.id.left_drawer : R.id.right_drawer);
            list.requestFocus();
        }
    }

    public void bind(View trigger, int gravity, int title, int side) {
        String menu = trigger.getContext().getString(title);
        drawers.setDrawerTitle(gravity, menu);
        trigger.setFocusableInTouchMode(false);
        trigger.setFocusable(true);
        trigger.setBackgroundResource(R.drawable.board_menu_focus);
        trigger.setOnClickListener(v -> open(drawers, gravity));
        trigger.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                // Clock labels use selected for marquee, not a toggle state.
                info.setSelected(false);
                if (side == 0) {
                    info.setContentDescription(menu);
                } else {
                    // Read the current time or player name only when queried.
                    String value = ((TextView)host).getText().toString();
                    int symbol = side == R.string.white ? R.string.white_square_character
                                                         : R.string.black_square_character;
                    String prefix = host.getContext().getString(symbol) + " ";
                    if (value.startsWith(prefix)) value = value.substring(prefix.length());
                    info.setContentDescription(host.getContext().getString(R.string.board_menu_clock,
                            host.getContext().getString(side), value, menu));
                }
            }
        });
    }

    @Override public void onDrawerOpened(View drawer) {
        if (drawer.isInTouchMode() || drawer.hasFocus()) return;
        opener = drawers.findFocus();
        drawer.requestFocus();
    }

    @Override public void onDrawerClosed(View drawer) {
        if (opener != null && !drawer.isInTouchMode() && opener.isShown())
            opener.requestFocus(View.FOCUS_FORWARD);
        opener = null;
    }
}
