package app.halotv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Everything kept on the device: account, favourites, resume positions. */
final class Store {
    private static final int MAX_RESUME = 60;

    private final SharedPreferences p;

    Store(Context c) {
        p = c.getSharedPreferences("halo", Context.MODE_PRIVATE);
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
    }

    /** Logs out and forgets favourites and history, which belong to that account. */
    void clearAccount() {
        p.edit().clear().apply();
    }

    // ---- settings ------------------------------------------------------

    String liveFormat() {
        return p.getString("liveFmt", "ts");
    }

    void setLiveFormat(String format) {
        p.edit().putString("liveFmt", format).apply();
    }

    int lastTab() {
        return p.getInt("tab", 0);
    }

    void setLastTab(int tab) {
        p.edit().putInt("tab", tab).apply();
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

    // ---- resume --------------------------------------------------------

    long resumePos(Item item) {
        JSONArray a = array("resume");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && item.key().equals(o.optString("k"))) return o.optLong("p", 0);
        }
        return 0;
    }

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
        JSONArray a = array("resume");
        for (int i = 0; i < a.length() && out.length() < MAX_RESUME; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !item.key().equals(o.optString("k"))) out.put(o);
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

    void clearHistory() {
        p.edit().remove("resume").apply();
    }

    /**
     * Most recent first. section: Item.VOD for films, Item.SERIES for
     * episodes, anything else for both.
     */
    List<Item> continueWatching(int section) {
        List<Item> out = new ArrayList<>();
        JSONArray a = array("resume");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            JSONObject raw = o == null ? null : o.optJSONObject("i");
            if (raw == null) continue;
            Item it = Item.fromJson(raw);
            if (section == Item.VOD && it.type != Item.VOD) continue;
            if (section == Item.SERIES && it.type != Item.EPISODE) continue;
            it.resumePos = o.optLong("p", 0);
            it.duration = o.optLong("d", 0);
            out.add(it);
        }
        return out;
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
