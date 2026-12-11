package app.halotv;

import android.net.Uri;
import android.util.Base64;
import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/** Client for the Xtream Codes "player_api.php" interface. Blocking: call off the main thread. */
final class XtreamApi {
    static final String UA = "HaloTV/1.0 (Android TV)";

    static final class Season {
        int number;
        final List<Item> episodes = new ArrayList<>();
    }

    /** Details of a film or of a series. */
    static final class Info {
        String plot = "";
        String backdrop = "";
        String cover = "";
        String genre = "";
        String year = "";
        String duration = "";
        String rating = "";
        String cast = "";
        String director = "";
        final List<Season> seasons = new ArrayList<>();
    }

    final String base;
    final String user;
    final String pass;

    XtreamApi(String server, String user, String pass) {
        this.base = normalizeServer(server);
        this.user = user;
        this.pass = pass;
    }

    /** "exemple.com:8080/get.php?x=y" becomes "http://exemple.com:8080". */
    static String normalizeServer(String s) {
        s = s == null ? "" : s.trim();
        if (s.isEmpty()) return s;
        if (!s.matches("(?i)^https?://.*")) s = "http://" + s;
        int start = s.indexOf("://") + 3;
        int cut = s.length();
        for (int i = start; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                cut = i;
                break;
            }
        }
        return s.substring(0, cut);
    }

    // ---- calls ---------------------------------------------------------

    /** Returns the full answer (user_info + server_info) or throws when the login is refused. */
    JSONObject authenticate() throws Exception {
        JSONObject root = new JSONObject(text(api(null)));
        JSONObject info = root.optJSONObject("user_info");
        if (info == null || info.optInt("auth", 0) != 1) {
            throw new IOException("identifiants refusés par le serveur");
        }
        return root;
    }

    List<Category> categories(int type) throws IOException {
        String action = type == Item.LIVE ? "get_live_categories"
                : type == Item.VOD ? "get_vod_categories" : "get_series_categories";
        List<Category> out = new ArrayList<>();
        try (JsonReader r = reader(api(action))) {
            if (r.peek() != JsonToken.BEGIN_ARRAY) return out;
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) {
                    r.skipValue();
                    continue;
                }
                Category c = new Category();
                r.beginObject();
                while (r.hasNext()) {
                    String name = r.nextName();
                    if ("category_id".equals(name)) c.id = str(r);
                    else if ("category_name".equals(name)) c.name = str(r).trim();
                    else r.skipValue();
                }
                r.endObject();
                if (!c.id.isEmpty()) out.add(c);
            }
            r.endArray();
        }
        return out;
    }

    /**
     * Channels, films or series. categoryId null = everything.
     * light = skip the long texts (used when loading the whole catalogue).
     */
    List<Item> items(int type, String categoryId, boolean light) throws IOException {
        String action = type == Item.LIVE ? "get_live_streams"
                : type == Item.VOD ? "get_vod_streams" : "get_series";
        List<Item> out = new ArrayList<>();
        try (JsonReader r = reader(api(action, "category_id", categoryId))) {
            if (r.peek() != JsonToken.BEGIN_ARRAY) return out;
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) {
                    r.skipValue();
                    continue;
                }
                Item it = new Item();
                it.type = type;
                r.beginObject();
                while (r.hasNext()) {
                    switch (r.nextName()) {
                        case "stream_id":
                        case "series_id":
                            it.id = str(r);
                            break;
                        case "name":
                            it.name = str(r).trim();
                            break;
                        case "stream_icon":
                        case "cover":
                            it.icon = str(r).trim();
                            break;
                        case "category_id":
                            it.categoryId = str(r);
                            break;
                        case "container_extension":
                            it.ext = str(r).trim();
                            break;
                        case "rating":
                            it.rating = str(r);
                            break;
                        case "plot":
                            if (light) r.skipValue();
                            else it.plot = str(r).trim();
                            break;
                        case "genre":
                            it.genre = str(r).trim();
                            break;
                        case "releaseDate":
                        case "release_date":
                        case "releasedate":
                        case "year": {
                            String v = str(r).trim();
                            if (!v.isEmpty()) it.year = v.length() > 4 ? v.substring(0, 4) : v;
                            break;
                        }
                        case "backdrop_path":
                            it.backdrop = firstString(r);
                            break;
                        case "added":
                        case "last_modified":
                            it.added = toLong(str(r));
                            break;
                        default:
                            r.skipValue();
                    }
                }
                r.endObject();
                if (!it.id.isEmpty()) out.add(it);
            }
            r.endArray();
        }
        return out;
    }

    Info vodInfo(String vodId) throws Exception {
        JSONObject root = new JSONObject(text(api("get_vod_info", "vod_id", vodId)));
        Info out = new Info();
        fill(out, root.optJSONObject("info"));
        return out;
    }

    Info seriesInfo(Item series) throws Exception {
        JSONObject root = new JSONObject(text(api("get_series_info", "series_id", series.id)));
        Info out = new Info();
        fill(out, root.optJSONObject("info"));
        Object eps = root.opt("episodes");
        if (eps instanceof JSONObject) {
            JSONObject o = (JSONObject) eps;
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                addSeason(out, series, toInt(k, 0), o.optJSONArray(k));
            }
        } else if (eps instanceof JSONArray) {
            JSONArray a = (JSONArray) eps;
            for (int i = 0; i < a.length(); i++) addSeason(out, series, i + 1, a.optJSONArray(i));
        }
        Collections.sort(out.seasons, new Comparator<Season>() {
            @Override
            public int compare(Season a, Season b) {
                return a.number - b.number;
            }
        });
        return out;
    }

    /** Titles of the current and of the next programme; empty strings when the guide has nothing. */
    String[] nowNext(String streamId) throws Exception {
        String[] out = {"", ""};
        JSONObject root = new JSONObject(text(api("get_short_epg", "stream_id", streamId, "limit", "2")));
        JSONArray a = root.optJSONArray("epg_listings");
        if (a == null) return out;
        for (int i = 0; i < a.length() && i < 2; i++) {
            JSONObject e = a.optJSONObject(i);
            if (e != null) out[i] = decode(s(e, "title"));
        }
        return out;
    }

    // ---- stream addresses ----------------------------------------------

    String streamUrl(Item it, String liveFormat) {
        String creds = "/" + Uri.encode(user) + "/" + Uri.encode(pass) + "/" + it.id;
        if (it.type == Item.LIVE) return base + "/live" + creds + "." + liveFormat;
        String ext = it.ext.isEmpty() ? "mp4" : it.ext;
        if (it.type == Item.EPISODE) return base + "/series" + creds + "." + ext;
        return base + "/movie" + creds + "." + ext;
    }

    // ---- parsing helpers -----------------------------------------------

    private static void fill(Info out, JSONObject i) {
        if (i == null) return;
        out.plot = first(i, "plot", "description");
        out.genre = s(i, "genre");
        String date = first(i, "releasedate", "releaseDate", "release_date");
        out.year = date.length() > 4 ? date.substring(0, 4) : date;
        out.duration = s(i, "duration");
        out.rating = s(i, "rating");
        out.cast = first(i, "cast", "actors");
        out.director = s(i, "director");
        out.cover = first(i, "movie_image", "cover_big", "cover");
        Object b = i.opt("backdrop_path");
        if (b instanceof JSONArray) {
            JSONArray arr = (JSONArray) b;
            if (arr.length() > 0 && !arr.isNull(0)) out.backdrop = arr.optString(0, "");
        } else if (b instanceof String) {
            out.backdrop = ((String) b).trim();
        }
    }

    private static void addSeason(Info out, Item series, int number, JSONArray arr) {
        if (arr == null || arr.length() == 0) return;
        Season season = new Season();
        season.number = number;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            Item it = new Item();
            it.type = Item.EPISODE;
            it.id = s(e, "id");
            it.name = s(e, "title");
            it.ext = s(e, "container_extension");
            it.episode = toInt(s(e, "episode_num"), i + 1);
            it.season = toInt(s(e, "season"), number);
            it.seriesId = series.id;
            it.seriesName = series.name;
            it.icon = series.icon;
            it.backdrop = series.backdrop;
            JSONObject info = e.optJSONObject("info");
            if (info != null) {
                it.plot = s(info, "plot");
                it.sub = s(info, "duration");
                String image = s(info, "movie_image");
                if (!image.isEmpty()) it.backdrop = image;
            }
            if (it.backdrop.isEmpty()) it.backdrop = series.icon;
            if (!it.id.isEmpty()) season.episodes.add(it);
        }
        if (season.episodes.isEmpty()) return;
        if (season.episodes.get(0).season > 0) season.number = season.episodes.get(0).season;
        out.seasons.add(season);
    }

    private static String s(JSONObject o, String key) {
        if (o.isNull(key)) return "";
        Object v = o.opt(key);
        if (v instanceof JSONObject || v instanceof JSONArray) return "";
        return String.valueOf(v).trim();
    }

    private static String first(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = s(o, k);
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static int toInt(String v, int fallback) {
        try {
            return (int) Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long toLong(String v) {
        try {
            return (long) Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String decode(String base64) {
        if (base64.isEmpty()) return "";
        try {
            return new String(Base64.decode(base64, Base64.DEFAULT), StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException e) {
            return base64;
        }
    }

    /** Reads any scalar as text; Xtream servers mix numbers, strings and nulls freely. */
    private static String str(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.STRING || t == JsonToken.NUMBER) return r.nextString();
        if (t == JsonToken.BOOLEAN) return String.valueOf(r.nextBoolean());
        r.skipValue();
        return "";
    }

    /** A value that is either a string or a list of strings. */
    private static String firstString(JsonReader r) throws IOException {
        if (r.peek() != JsonToken.BEGIN_ARRAY) return str(r).trim();
        String first = "";
        r.beginArray();
        while (r.hasNext()) {
            if (first.isEmpty() && r.peek() == JsonToken.STRING) first = r.nextString().trim();
            else r.skipValue();
        }
        r.endArray();
        return first;
    }

    // ---- network -------------------------------------------------------

    private String api(String action, String... params) {
        StringBuilder sb = new StringBuilder(base).append("/player_api.php?username=").append(enc(user))
                .append("&password=").append(enc(pass));
        if (action != null) sb.append("&action=").append(action);
        for (int i = 0; i + 1 < params.length; i += 2) {
            if (params[i + 1] != null) sb.append('&').append(params[i]).append('=').append(enc(params[i + 1]));
        }
        return sb.toString();
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return v;
        }
    }

    /** Opens the address, following redirects by hand so that http to https hops work too. */
    private InputStream open(String address) throws IOException {
        String current = address;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json, */*");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null) throw new IOException("redirection sans adresse");
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("le serveur a répondu " + code);
            }
            return new BufferedInputStream(c.getInputStream(), 1 << 16);
        }
        throw new IOException("trop de redirections");
    }

    private String text(String address) throws IOException {
        try (InputStream in = open(address)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private JsonReader reader(String address) throws IOException {
        JsonReader r = new JsonReader(new InputStreamReader(open(address), StandardCharsets.UTF_8));
        r.setLenient(true);
        return r;
    }
}
