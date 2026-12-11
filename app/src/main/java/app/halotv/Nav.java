package app.halotv;

import android.app.Activity;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Nav {
    private Nav() {}

    /** What OK does on a card. */
    static void open(Activity a, Row row, Item item, int position) {
        if (item.type == Item.LIVE) {
            play(a, row.items, position, false);
        } else if (item.type == Item.EPISODE) {
            play(a, Collections.singletonList(item), 0, true);
        } else {
            Intent i = new Intent(a, DetailsActivity.class);
            i.putExtra("item", item.toJson().toString());
            a.startActivity(i);
        }
    }

    static void play(Activity a, List<Item> list, int index, boolean resume) {
        App.playlist = new ArrayList<>(list);
        App.playlistIndex = index;
        Intent i = new Intent(a, PlayerActivity.class);
        i.putExtra("resume", resume);
        a.startActivity(i);
    }
}
