package app.halotv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Everything kept on the device: account, settings, favourites, history, home shelves. */
final class Store {
    private static final int MAX_RESUME = 60;
    private static final int MAX_RECENT = 20;
    private static final int MAX_SEEN = 5000;

    private final SharedPreferences p;
    private final SharedPreferences cache;

    Store(Context c) {
        p = c.getSharedPreferences("halo", Context.MODE_PRIVATE);
        cache = c.getSharedPreferences("halo_cache", Context.MODE_PRIVATE);
    }

    // ---- account -------------------------------------------------------

    String server() {
        return p.getString("server", "");
    }

    String user() {
        return p.getString("user", "");
    }

    String pass() {
        return p.getString("pass", "");
    }

    boolean hasAccount() {
        return !server().isEmpty() && !user().isEmpty();
    }

    void saveAccount(String server, String user, String pass) {
        p.edit().putString("server", server).putString("user", user).putString("pass", pass).apply();
        cache.edit().clear().apply();
    }

    /** Logs out and forgets favourites and history, which belong to that account. */
    void clearAccount() {
        p.edit().clear().apply();
        cache.edit().clear().apply();
    }

    // ---- settings ------------------------------------------------------

    String liveFormat() {
        return p.getString("liveFmt", "ts");
    }

    void setLiveFormat(String format) {
        p.edit().putString("liveFmt", format).apply();
    }

    int lastTab() {
        return p.getInt("tab2", 0);
    }

    void setLastTab(int tab) {
        p.edit().putInt("tab2", tab).apply();
    }

    /** Hidden by default on devices whose video decoder cannot handle 4K. */
    boolean hide4k() {
        if (!p.contains("hide4k")) setHide4k(!Catalog.deviceDecodes4k());
        return p.getBoolean("hide4k", false);
    }

    void setHide4k(boolean hide) {
        p.edit().putBoolean("hide4k", hide).apply();
    }

    /** True = always decode sound in software (FFmpeg) instead of only when the device cannot. */
    boolean softwareAudio() {
        return p.getBoolean("swAudio", false);
    }

    void setSoftwareAudio(boolean on) {
        p.edit().putBoolean("swAudio", on).apply();
    }

    // ---- favourites ----------------------------------------------------

    List<Item> favorites(int type) {
        List<Item> out = new ArrayList<>();
        JSONArray a = array("favs");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Item it = Item.fromJson(o);
            if (it.type == type) out.add(it);
        }
        return out;
    }

    /** Changes whenever the favourites change. */
    String favoritesStamp() {
        return p.getString("favs", "");
    }

    boolean isFavorite(Item item) {
        JSONArray a = array("favs");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && item.key().equals(keyOf(o))) return true;
        }
        return false;
    }

    /** Returns true when the item is a favourite after the call. */
    boolean toggleFavorite(Item item) {
        JSONArray a = array("favs");
        JSONArray out = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (item.key().equals(keyOf(o))) {
                removed = true;
            } else {
                out.put(o);
            }
        }
        if (!removed) {
            JSONArray with = new JSONArray();
            with.put(item.toJson());
            for (int i = 0; i < out.length(); i++) with.put(out.opt(i));
            out = with;
        }
        p.edit().putString("favs", out.toString()).apply();
        return !removed;
    }

    // ---- continue watching ---------------------------------------------

    long resumePos(Item item) {
        JSONArray a = array("resume");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && item.key().equals(o.optString("k"))) return o.optLong("p", 0);
        }
        return 0;
    }

    /**
     * Remembers where to continue. A series keeps a single entry: its latest episode.
     * pos 0 with dur 0 means "next episode, not started yet".
     */
    void saveResume(Item item, long pos, long dur) {
        JSONArray out = new JSONArray();
        try {
            JSONObject entry = new JSONObject();
            entry.put("k", item.key());
            entry.put("p", pos);
            entry.put("d", dur);
            entry.put("i", item.toJson());
            out.put(entry);
        } catch (JSONException e) {
            return;
        }
        boolean episode = item.type == Item.EPISODE && !item.seriesId.isEmpty();
        JSONArray a = array("resume");
        for (int i = 0; i < a.length() && out.length() < MAX_RESUME; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || item.key().equals(o.optString("k"))) continue;
            if (episode && item.seriesId.equals(seriesOf(o))) continue;
            out.put(o);
        }
        p.edit().putString("resume", out.toString()).apply();
    }

    void clearResume(Item item) {
        JSONArray a = array("resume");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !item.key().equals(o.optString("k"))) out.put(o);
        }
        p.edit().putString("resume", out.toString()).apply();
    }

    /** Most recent first. section: Item.VOD for films, Item.SERIES for episodes, anything else for both. */
    List<Item> continueWatching(int section) {
        List<Item> out = new ArrayList<>();
        JSONArray a = array("resume");
        for (int i = 0; i < a.length(); i++) {
            Item it = resumeItem(a.optJSONObject(i));
            if (it == null) continue;
            if (section == Item.VOD && it.type != Item.VOD) continue;
            if (section == Item.SERIES && it.type != Item.EPISODE) continue;
            out.add(it);
        }
        return out;
    }

    /** The episode to continue for this series, or null. */
    Item resumeForSeries(String seriesId) {
        if (seriesId == null || seriesId.isEmpty()) return null;
        JSONArray a = array("resume");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && seriesId.equals(seriesOf(o))) return resumeItem(o);
        }
        return null;
    }

    private static Item resumeItem(JSONObject entry) {
        JSONObject raw = entry == null ? null : entry.optJSONObject("i");
        if (raw == null) return null;
        Item it = Item.fromJson(raw);
        it.resumePos = entry.optLong("p", 0);
        it.duration = entry.optLong("d", 0);
        return it;
    }

    private static String seriesOf(JSONObject entry) {
        JSONObject raw = entry.optJSONObject("i");
        if (raw == null || raw.optInt("t", Item.VOD) != Item.EPISODE) return "";
        return raw.optString("sid", "");
    }

    // ---- watched episodes and films ------------------------------------

    Set<String> seenKeys() {
        return new HashSet<>(p.getStringSet("seen", Collections.<String>emptySet()));
    }

    void markSeen(Item item) {
        Set<String> seen = seenKeys();
        if (seen.size() > MAX_SEEN) seen.clear();
        if (seen.add(item.key())) p.edit().putStringSet("seen", seen).apply();
    }

    // ---- recently watched channels -------------------------------------

    List<Item> recentChannels() {
        List<Item> out = new ArrayList<>();
        JSONArray a = array("recent");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(Item.fromJson(o));
        }
        return out;
    }

    void addRecentChannel(Item item) {
        JSONArray out = new JSONArray();
        out.put(item.toJson());
        JSONArray a = array("recent");
        for (int i = 0; i < a.length() && out.length() < MAX_RECENT; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !item.key().equals(keyOf(o))) out.put(o);
        }
        p.edit().putString("recent", out.toString()).apply();
    }

    void clearHistory() {
        p.edit().remove("resume").remove("seen").remove("recent").apply();
    }

    // ---- home shelves computed from the catalogue ----------------------

    String feed() {
        return cache.getString("feed", "");
    }

    long feedTime() {
        return cache.getLong("feedTime", 0);
    }

    void saveFeed(String json) {
        cache.edit().putString("feed", json).putLong("feedTime", System.currentTimeMillis()).apply();
    }

    void clearFeed() {
        cache.edit().clear().apply();
    }

    // ---- helpers -------------------------------------------------------

    private JSONArray array(String key) {
        try {
            return new JSONArray(p.getString(key, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static String keyOf(JSONObject item) {
        return item.optInt("t", Item.VOD) + ":" + item.optString("id", "");
    }
}
