package app.halotv;

import org.json.JSONException;
import org.json.JSONObject;

/** A channel, a film, a series or an episode. */
final class Item {
    static final int LIVE = 0;
    static final int VOD = 1;
    static final int SERIES = 2;
    static final int EPISODE = 3;

    int type;
    String id = "";
    String name = "";
    String icon = "";
    String categoryId = "";
    String ext = "";
    String rating = "";
    String plot = "";
    String backdrop = "";
    String year = "";
    String genre = "";
    String sub = "";
    String seriesId = "";
    String seriesName = "";
    int season;
    int episode;
    /** When the server added it (seconds since 1970), 0 when unknown. */
    long added;

    /** Filled only for "continue watching" entries. */
    long resumePos;
    long duration;
    /** Lower-case, accent-free name used by the search. */
    String norm;
    /** The name taken apart (title, version marks); filled on first use by Titles.of. */
    Titles.Parsed parsed;

    String key() {
        return type + ":" + id;
    }

    String title() {
        if (type != EPISODE) return name;
        String head = seriesName.isEmpty() ? "" : seriesName + " · ";
        return head + "S" + season + " E" + episode;
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("t", type);
            o.put("id", id);
            o.put("n", name);
            o.put("ic", icon);
            o.put("c", categoryId);
            o.put("e", ext);
            o.put("r", rating);
            o.put("p", plot);
            o.put("b", backdrop);
            o.put("y", year);
            o.put("g", genre);
            o.put("sub", sub);
            o.put("sid", seriesId);
            o.put("sn", seriesName);
            o.put("s", season);
            o.put("ep", episode);
            o.put("a", added);
        } catch (JSONException ignored) {
            // Only thrown for invalid numbers, which we never put.
        }
        return o;
    }

    static Item fromJson(JSONObject o) {
        Item it = new Item();
        it.type = o.optInt("t", VOD);
        it.id = o.optString("id", "");
        it.name = o.optString("n", "");
        it.icon = o.optString("ic", "");
        it.categoryId = o.optString("c", "");
        it.ext = o.optString("e", "");
        it.rating = o.optString("r", "");
        it.plot = o.optString("p", "");
        it.backdrop = o.optString("b", "");
        it.year = o.optString("y", "");
        it.genre = o.optString("g", "");
        it.sub = o.optString("sub", "");
        it.seriesId = o.optString("sid", "");
        it.seriesName = o.optString("sn", "");
        it.season = o.optInt("s", 0);
        it.episode = o.optInt("ep", 0);
        it.added = o.optLong("a", 0);
        return it;
    }

    static Item fromString(String json) {
        if (json == null) return null;
        try {
            return fromJson(new JSONObject(json));
        } catch (JSONException e) {
            return null;
        }
    }
}
