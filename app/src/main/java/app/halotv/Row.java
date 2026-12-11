package app.halotv;

import android.os.Parcelable;

import java.util.List;

/** One horizontal shelf: a category (loaded on demand) or a local list. */
final class Row {
    static final int IDLE = 0;
    static final int LOADING = 1;
    static final int READY = 2;
    static final int ERROR = 3;

    final String title;
    final int type;
    final String categoryId;

    List<Item> items;
    int state = IDLE;
    /** Horizontal scroll position, kept while the row is off screen. */
    Parcelable scroll;
    /** Set for home shelves computed from the whole catalogue (see HomeFeed). */
    String feedKey;

    Row(String title, int type, String categoryId) {
        this.title = title;
        this.type = type;
        this.categoryId = categoryId;
    }

    static Row ready(String title, int type, List<Item> items) {
        Row r = new Row(title, type, null);
        r.items = items;
        r.state = READY;
        return r;
    }
}
