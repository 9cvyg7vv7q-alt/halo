package app.halotv;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Whole lists of channels, films and series (kept in memory once downloaded) and the 4K filter. */
final class Catalog {
    private static final Pattern UHD =
            Pattern.compile("(?<![a-z0-9])(4k|uhd|2160p?)(?![a-z0-9])", Pattern.CASE_INSENSITIVE);
    private static final Object[] LOCKS = {new Object(), new Object(), new Object()};
    @SuppressWarnings("unchecked")
    private static final List<Item>[] LISTS = new List[3];

    private Catalog() {}

    /** Everything of one kind (Item.LIVE, VOD or SERIES), downloaded once. Blocking. */
    static List<Item> all(int type) throws IOException {
        synchronized (LOCKS[type]) {
            if (LISTS[type] == null) LISTS[type] = App.api().items(type, null, true);
            return LISTS[type];
        }
    }

    static void clear() {
        for (int i = 0; i < LISTS.length; i++) {
            synchronized (LOCKS[i]) {
                LISTS[i] = null;
            }
        }
    }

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
}
