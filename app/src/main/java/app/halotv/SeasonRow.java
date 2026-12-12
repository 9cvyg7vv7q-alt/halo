package app.halotv;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;

/**
 * The row of season buttons. Coming from outside (the buttons above, the episodes below),
 * the remote can only land on the season shown, never on the nearest one; once inside,
 * left and right move between seasons as usual.
 */
public class SeasonRow extends LinearLayout {
    /** Index of the season shown, -1 before the episodes are loaded. */
    int selected = -1;

    public SeasonRow(Context context) {
        super(context);
    }

    public SeasonRow(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public void addFocusables(ArrayList<View> views, int direction, int focusableMode) {
        if (!hasFocus() && selected >= 0 && selected < getChildCount()) {
            View shown = getChildAt(selected);
            if (shown.getVisibility() == VISIBLE && shown.isFocusable()) {
                views.add(shown);
                return;
            }
        }
        super.addFocusables(views, direction, focusableMode);
    }

    /** Gives the focus to the season shown. */
    boolean focusShown() {
        return selected >= 0 && selected < getChildCount() && getChildAt(selected).requestFocus();
    }
}
