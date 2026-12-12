package app.halotv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Shelves of the home screen that come from the whole catalogue: latest additions, best rated,
 * random picks. They are computed in the background and kept on the device, so the home screen
 * opens instantly the next time. A title that exists in several versions shows once.
 */
final class HomeFeed {
    static final String[] KEYS = {"recent_vod", "recent_series", "top_vod", "top_series", "discover"};
    static final String[] TITLES = {"Derniers films ajoutés", "Dernières séries ajoutées",
            "Films les mieux notés", "Séries les mieux notées", "À découvrir"};
    static final int[] TYPES = {Item.VOD, Item.SERIES, Item.VOD, Item.SERIES, Item.VOD};

    private static final long MAX_AGE_MS = 24L * 3600 * 1000;
    private static final int SIZE = 40;

    private HomeFeed() {}

    /** What the last refresh stored; empty when there is nothing yet. */
    static Map<String, List<Item>> cached() {
        Map<String, List<Item>> out = new HashMap<>();
        String raw = App.store().feed();
        if (raw.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(raw);
            for (String key : KEYS) {
                JSONArray a = root.optJSONArray(key);
                if (a == null) continue;
                List<Item> list = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) list.add(Item.fromJson(o));
                }
                out.put(key, list);
            }
        } catch (JSONException e) {
            // Unreadable: behave as if nothing was stored.
        }
        return out;
    }

    static boolean stale() {
        return System.currentTimeMillis() - App.store().feedTime() > MAX_AGE_MS;
    }

    /** Downloads the film and series lists, derives the shelves and stores them. Blocking. */
    static Map<String, List<Item>> refresh() throws Exception {
        List<Item> films = null;
        List<Item> series = null;
        Exception failure = null;
        try {
            films = Catalog.visible(Catalog.fresh(Item.VOD));
        } catch (IOException e) {
            failure = e;
        }
        try {
            series = Catalog.visible(Catalog.fresh(Item.SERIES));
        } catch (IOException e) {
            failure = e;
        }
        if (films == null && series == null) {
            throw failure != null ? failure : new IOException("catalogue indisponible");
        }

        Map<String, List<Item>> out = new HashMap<>();
        if (films != null) {
            out.put(KEYS[0], newest(films));
            out.put(KEYS[2], best(films));
            out.put(KEYS[4], random(films));
        }
        if (series != null) {
            out.put(KEYS[1], newest(series));
            out.put(KEYS[3], best(series));
        }

        JSONObject root = new JSONObject();
        for (Map.Entry<String, List<Item>> e : out.entrySet()) {
            JSONArray a = new JSONArray();
            for (Item it : e.getValue()) a.put(it.toJson());
            root.put(e.getKey(), a);
        }
        App.store().saveFeed(root.toString());
        return out;
    }

    private static List<Item> newest(List<Item> all) {
        boolean dated = false;
        for (Item it : all) {
            if (it.added > 0) {
                dated = true;
                break;
            }
        }
        List<Item> out = new ArrayList<>();
        if (!dated) {
            // No dates from this server: lists are usually in order of arrival, so take the end.
            for (int i = all.size() - 1; i >= 0 && out.size() < SIZE * 8; i--) out.add(all.get(i));
            return Titles.unique(out, SIZE);
        }
        List<Item> sorted = new ArrayList<>(all);
        Collections.sort(sorted, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return Long.compare(b.added, a.added);
            }
        });
        // The same title often arrives in several versions on the same day: show it once.
        return Titles.unique(sorted, SIZE);
    }

    private static List<Item> best(List<Item> all) {
        final Map<Item, Double> scores = new HashMap<>();
        List<Item> rated = new ArrayList<>();
        for (Item it : all) {
            double r = rating(it);
            if (r > 0 && !it.icon.isEmpty()) {
                scores.put(it, r);
                rated.add(it);
            }
        }
        Collections.sort(rated, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                int byScore = Double.compare(scores.get(b), scores.get(a));
                return byScore != 0 ? byScore : Long.compare(b.added, a.added);
            }
        });
        return Titles.unique(rated, SIZE);
    }

    private static List<Item> random(List<Item> all) {
        List<Item> withPicture = new ArrayList<>();
        for (Item it : all) {
            if (!it.icon.isEmpty()) withPicture.add(it);
        }
        Collections.shuffle(withPicture, new Random());
        return Titles.unique(withPicture, SIZE);
    }

    private static double rating(Item it) {
        try {
            double r = Double.parseDouble(it.rating.trim().replace(',', '.'));
            return r > 10 ? 0 : r;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
