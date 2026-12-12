package app.halotv;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Whole lists of channels, films and series. They are downloaded once, kept in memory and
 * written to the device, so that the search and the "versions" of a title are ready at once
 * the next time the app starts. Also holds the categories and the 4K filter.
 *
 * The lists can be large (tens of thousands of titles): memory holds them softly, so the
 * system may take them back when it runs short; they are then read again from the device.
 */
final class Catalog {
    /** A list on the device older than this is downloaded again in the background. */
    private static final long FRESH_MS = 12L * 3600 * 1000;
    /** A list on the device older than this is not used at all. */
    private static final long KEEP_MS = 7L * 24 * 3600 * 1000;
    private static final long CATEGORIES_MS = 6L * 3600 * 1000;
    private static final int MAGIC = 0x48414C4F;
    private static final int FORMAT = 1;
    private static final int MAX_TEXT = 4000;

    private static final Pattern UHD =
            Pattern.compile("(?<![a-z0-9])(4k|uhd|2160p?)(?![a-z0-9])", Pattern.CASE_INSENSITIVE);
    private static final Object[] LOCKS = {new Object(), new Object(), new Object()};
    private static final Object[] DOWNLOADS = {new Object(), new Object(), new Object()};
    private static final Object[] CATEGORY_LOCKS = {new Object(), new Object(), new Object()};
    @SuppressWarnings("unchecked")
    private static final SoftReference<List<Item>>[] LISTS = new SoftReference[3];
    /** When LISTS[type] came from the server. */
    private static final long[] TIMES = new long[3];
    private static final int[] LIST_EPOCHS = new int[3];
    @SuppressWarnings("unchecked")
    private static final List<Category>[] CATEGORIES = new List[3];
    private static final long[] CATEGORY_TIMES = new long[3];
    private static final int[] CATEGORY_EPOCHS = new int[3];

    /**
     * Changes when the account changes. What was loaded under an older value is dropped the next
     * time it is asked for, and a download still running is thrown away. This way clear() never
     * has to wait for a download to finish.
     */
    private static volatile int epoch;
    private static boolean warming;

    private Catalog() {}

    /** Everything of one kind (Item.LIVE, VOD or SERIES): memory, else device, else server. Blocking. */
    static List<Item> all(int type) throws IOException {
        return load(type, KEEP_MS);
    }

    /** Same, but downloaded again when what we have is more than half a day old. Blocking. */
    static List<Item> fresh(int type) throws IOException {
        return load(type, FRESH_MS);
    }

    private static List<Item> load(int type, long maxAge) throws IOException {
        long[] time = new long[1];
        List<Item> held = held(type, time);
        if (held != null && recent(time[0], maxAge)) return held;
        // One download at a time per kind; meanwhile all() still answers with the copy on the device.
        synchronized (DOWNLOADS[type]) {
            held = held(type, time);
            if (held != null && recent(time[0], maxAge)) return held;
            int started = epoch;
            int stamp = accountStamp();
            try {
                List<Item> list = App.api().items(type, null, true);
                if (started != epoch) throw new IOException("compte modifié pendant le chargement");
                prepare(list);
                if (list.isEmpty()) {
                    // Nothing of this kind, or a server hiccup: do not keep it.
                    return held != null ? held : list;
                }
                long now = System.currentTimeMillis();
                synchronized (LOCKS[type]) {
                    if (LIST_EPOCHS[type] == started) {
                        LISTS[type] = new SoftReference<>(list);
                        TIMES[type] = now;
                    }
                }
                File f = file(type);
                if (f != null && started == epoch) {
                    write(f, list, now, stamp);
                    // Cleared while writing: do not leave a file that clear() meant to remove.
                    if (started != epoch) f.delete();
                }
                return list;
            } catch (IOException | RuntimeException e) {
                // An older list is better than none.
                if (started == epoch && held != null) return held;
                throw e;
            }
        }
    }

    /** What memory or the device holds for this kind, at most a week old, or null. Sets time[0]. */
    private static List<Item> held(int type, long[] time) {
        synchronized (LOCKS[type]) {
            int current = epoch;
            if (LIST_EPOCHS[type] != current) {
                LISTS[type] = null;
                TIMES[type] = 0;
                LIST_EPOCHS[type] = current;
            }
            List<Item> list = LISTS[type] == null ? null : LISTS[type].get();
            if (list == null) {
                File f = file(type);
                long[] stored = new long[1];
                list = f == null ? null : read(f, type, accountStamp(), stored);
                if (list != null && recent(stored[0], KEEP_MS)) {
                    LISTS[type] = new SoftReference<>(list);
                    TIMES[type] = stored[0];
                } else {
                    list = null;
                }
            }
            time[0] = TIMES[type];
            return list != null && recent(TIMES[type], KEEP_MS) ? list : null;
        }
    }

    private static boolean recent(long time, long maxAge) {
        long age = System.currentTimeMillis() - time;
        return age >= 0 && age <= maxAge;
    }

    /** Downloads in the background, once per start of the app, what is missing or getting old. */
    static void warm() {
        synchronized (Catalog.class) {
            if (warming) return;
            warming = true;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Leave the first seconds to the screen the user is looking at.
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    return;
                }
                for (int type : new int[] {Item.SERIES, Item.VOD, Item.LIVE}) {
                    try {
                        fresh(type);
                    } catch (Exception | OutOfMemoryError e) {
                        // Will be tried again when the list is needed.
                    }
                }
            }
        }, "catalogue");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    /** Forgets everything, on the device too. Call when the account changes or to force a reload. */
    static void clear() {
        synchronized (Catalog.class) {
            epoch++;
            warming = false;
        }
        for (int i = 0; i < LISTS.length; i++) {
            File f = file(i);
            if (f != null && f.exists() && !f.delete()) f.deleteOnExit();
        }
    }

    // ---- categories ----------------------------------------------------

    /** Categories of one kind, asked from the server at most every few hours. Blocking. */
    static List<Category> categories(int type) throws IOException {
        synchronized (CATEGORY_LOCKS[type]) {
            int started = epoch;
            if (CATEGORY_EPOCHS[type] != started) {
                CATEGORIES[type] = null;
                CATEGORY_EPOCHS[type] = started;
            }
            if (CATEGORIES[type] != null && recent(CATEGORY_TIMES[type], CATEGORIES_MS)) return CATEGORIES[type];
            List<Category> list = App.api().categories(type);
            if (started == epoch && !list.isEmpty()) {
                CATEGORIES[type] = list;
                CATEGORY_TIMES[type] = System.currentTimeMillis();
            }
            return list;
        }
    }

    /** Category names by id, or an empty map when the server cannot be reached. Blocking. */
    static Map<String, String> categoryNames(int type) {
        Map<String, String> out = new HashMap<>();
        try {
            for (Category c : categories(type)) out.put(c.id, c.name);
        } catch (IOException | RuntimeException e) {
            // Names are a comfort only.
        }
        return out;
    }

    // ---- 4K ------------------------------------------------------------

    static boolean is4k(String name) {
        return name != null && UHD.matcher(name).find();
    }

    /** The list without 4K titles when the setting asks for it; the same list otherwise. */
    static List<Item> visible(List<Item> items) {
        if (!App.store().hide4k()) return items;
        List<Item> out = new ArrayList<>(items.size());
        for (Item it : items) {
            if (!is4k(it.name)) out.add(it);
        }
        return out;
    }

    /** True when a video decoder of this device accepts 3840x2160 HEVC. */
    static boolean deviceDecodes4k() {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (!"video/hevc".equalsIgnoreCase(type)) continue;
                    MediaCodecInfo.VideoCapabilities video =
                            info.getCapabilitiesForType(type).getVideoCapabilities();
                    if (video != null && video.isSizeSupported(3840, 2160)) return true;
                }
            }
        } catch (RuntimeException e) {
            // Some devices throw while listing codecs; treat as "cannot".
        }
        return false;
    }

    // ---- copy on the device --------------------------------------------

    /** Search form of the names, and one shared copy of the short texts that repeat a lot. */
    private static void prepare(List<Item> list) {
        Map<String, String> shared = new HashMap<>();
        for (Item it : list) {
            it.norm = Titles.plain(it.name);
            it.categoryId = share(shared, it.categoryId);
            it.ext = share(shared, it.ext);
            it.year = share(shared, it.year);
            it.rating = share(shared, it.rating);
            it.genre = share(shared, it.genre);
        }
    }

    private static String share(Map<String, String> shared, String value) {
        if (value.isEmpty()) return "";
        String first = shared.get(value);
        if (first != null) return first;
        if (shared.size() < 20000) shared.put(value, value);
        return value;
    }

    private static File file(int type) {
        File dir = App.dir();
        return dir == null ? null : new File(dir, "catalogue" + type + ".bin");
    }

    /** Tells the lists of one account from those of another, without storing the account itself. */
    private static int accountStamp() {
        Store store = App.store();
        return (store.server() + "\n" + store.user()).hashCode();
    }

    /** The list stored in the file, or null when it is missing, unreadable or from another account. */
    static List<Item> read(File f, int type, int stamp, long[] timeOut) {
        if (!f.isFile()) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16))) {
            if (in.readInt() != MAGIC || in.readInt() != FORMAT || in.readInt() != stamp) return null;
            long time = in.readLong();
            int count = in.readInt();
            if (count <= 0 || count > 3000000) return null;
            List<Item> list = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                Item it = new Item();
                it.type = type;
                it.id = in.readUTF();
                it.name = in.readUTF();
                it.icon = in.readUTF();
                it.categoryId = in.readUTF();
                it.ext = in.readUTF();
                it.rating = in.readUTF();
                it.year = in.readUTF();
                it.genre = in.readUTF();
                it.backdrop = in.readUTF();
                it.added = in.readLong();
                list.add(it);
            }
            prepare(list);
            timeOut[0] = time;
            return list;
        } catch (IOException | RuntimeException e) {
            // Unreadable or cut short: it will be downloaded again.
            return null;
        }
    }

    /** Writes next to the file first, then swaps, so that a cut never leaves half a list. */
    static boolean write(File f, List<Item> list, long time, int stamp) {
        File tmp = new File(f.getPath() + ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16))) {
                out.writeInt(MAGIC);
                out.writeInt(FORMAT);
                out.writeInt(stamp);
                out.writeLong(time);
                out.writeInt(list.size());
                for (Item it : list) {
                    out.writeUTF(cut(it.id));
                    out.writeUTF(cut(it.name));
                    out.writeUTF(cut(it.icon));
                    out.writeUTF(cut(it.categoryId));
                    out.writeUTF(cut(it.ext));
                    out.writeUTF(cut(it.rating));
                    out.writeUTF(cut(it.year));
                    out.writeUTF(cut(it.genre));
                    out.writeUTF(cut(it.backdrop));
                    out.writeLong(it.added);
                }
            }
            if (tmp.renameTo(f)) return true;
            // Some file systems refuse to replace: remove the old one first.
            if (f.delete() && tmp.renameTo(f)) return true;
            tmp.delete();
            return false;
        } catch (IOException | RuntimeException e) {
            // No room or no access: the list stays in memory only.
            tmp.delete();
            return false;
        }
    }

    /** DataOutputStream.writeUTF refuses texts above 65535 bytes. */
    private static String cut(String s) {
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) : s;
    }
}
