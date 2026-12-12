package app.halotv;

import android.app.Activity;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Nav {
    private Nav() {}

    /**
     * What OK does on a card: a channel plays at once; a film, a series or an episode to
     * continue opens its page, where the first button resumes.
     */
    static void open(Activity a, Row row, Item item, int position) {
        if (item.type == Item.LIVE) {
            play(a, row.items, position, false);
            return;
        }
        Item target = item;
        if (item.type == Item.EPISODE) {
            if (item.seriesId.isEmpty()) {
                play(a, Collections.singletonList(item), 0, true);
                return;
            }
            target = seriesOf(item);
        }
        Intent i = new Intent(a, DetailsActivity.class);
        i.putExtra("item", target.toJson().toString());
        a.startActivity(i);
    }

    /** The series an episode belongs to, with what the episode knows about it. */
    static Item seriesOf(Item episode) {
        Item series = new Item();
        series.type = Item.SERIES;
        series.id = episode.seriesId;
        series.name = episode.seriesName;
        series.icon = episode.icon;
        return series;
    }

    static void play(Activity a, List<Item> list, int index, boolean resume) {
        App.playlist = new ArrayList<>(list);
        App.playlistIndex = index;
        Intent i = new Intent(a, PlayerActivity.class);
        i.putExtra("resume", resume);
        a.startActivity(i);
    }
}
