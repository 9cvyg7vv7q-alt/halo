package app.halotv;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the names that IPTV servers give to films and series ("FR - House of the Dragon 4K",
 * "House of the Dragon (VOSTFR)") to find the title itself and the version marks around it,
 * so that every version of one title can be offered on the same page.
 */
final class Titles {

    /** What a name says once taken apart. */
    static final class Parsed {
        /** The bare title, lower case without accents: "house of the dragon". */
        String key = "";
        /** Year written between brackets in the name, or "". */
        String year = "";
        /** Quality and edition marks, shown on the posters: "4K", "VOSTFR". */
        String badge = "";
        /** Every mark, language codes included, to name a version: "FR · 4K". */
        String label = "";

        /** Same title, and no two different years. */
        boolean matches(Parsed other) {
            return !key.isEmpty() && key.equals(other.key)
                    && (year.isEmpty() || other.year.isEmpty() || year.equals(other.year));
        }
    }

    /** Marks shown as a sticker on the posters; the others only name the version. */
    private static final Set<String> BADGES = new HashSet<>(Arrays.asList(
            "4K", "HDR", "HDR10", "VOSTFR", "VOST", "MULTI"));

    /** Marks dropped wherever they stand in a name. */
    private static final Set<String> ANYWHERE = new HashSet<>(Arrays.asList(
            "4k", "uhd", "2160p", "1080p", "720p", "480p", "fhd", "hd", "sd", "hevc", "h265", "x265",
            "h264", "x264", "hdr", "hdr10", "vostfr", "vost", "vff", "vfq", "vf", "truefrench", "multi",
            "bluray", "webrip", "hdtv", "hdrip", "dvdrip", "hdcam"));

    /** Language marks, dropped only at the start or at the end of a name: they are also plain words. */
    private static final Set<String> AT_EDGE = new HashSet<>(Arrays.asList(
            "fr", "fre", "french", "en", "eng", "english", "vo", "ar", "ara", "arabic", "de", "ger",
            "german", "es", "esp", "spa", "spanish", "it", "ita", "italian", "tr", "tur", "turkish", "nl",
            "pt", "por", "pl", "ru", "rus", "uk", "us", "usa", "sub", "subs", "dub", "lat", "latino", "hindi"));

    /** Accent-free lower-case form of the letters U+00C0 to U+017F. */
    private static final String[] LATIN = new String[0x180 - 0xC0];

    static {
        for (int c = 0xC0; c < 0x180; c++) {
            String lower = String.valueOf((char) c).toLowerCase(Locale.ROOT);
            String plain;
            switch (lower.charAt(0)) {
                case 'æ':
                    plain = "ae";
                    break;
                case 'œ':
                    plain = "oe";
                    break;
                case 'ß':
                    plain = "ss";
                    break;
                case 'ø':
                    plain = "o";
                    break;
                case 'đ':
                case 'ð':
                    plain = "d";
                    break;
                case 'ł':
                    plain = "l";
                    break;
                case 'þ':
                    plain = "th";
                    break;
                case 'ı':
                    plain = "i";
                    break;
                default:
                    char base = Normalizer.normalize(lower, Normalizer.Form.NFD).charAt(0);
                    plain = base < 0x80 ? String.valueOf(base) : lower;
            }
            LATIN[c - 0xC0] = plain;
        }
    }

    private Titles() {}

    /** Lower case without accents, so that "téléfoot" finds "TELEFOOT". */
    static String plain(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                sb.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
            } else if (c >= 0xC0 && c < 0x180) {
                sb.append(LATIN[c - 0xC0]);
            } else if (Character.getType(c) != Character.NON_SPACING_MARK) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString().trim();
    }

    /** The name of the item taken apart; worked out once per item. */
    static Parsed of(Item it) {
        if (it.parsed == null) it.parsed = parse(it.type == Item.EPISODE ? it.seriesName : it.name);
        return it.parsed;
    }

    static Parsed parse(String name) {
        Parsed out = new Parsed();
        if (name == null || name.isEmpty()) return out;
        List<String> langs = new ArrayList<>();
        List<String> marks = new ArrayList<>();

        // 1. Parts between brackets: "(2022)" is the year, anything else names a version.
        StringBuilder rest = new StringBuilder(name.length());
        int i = 0;
        while (i < name.length()) {
            char c = name.charAt(i);
            char close = c == '[' ? ']' : c == '(' ? ')' : c == '{' ? '}' : 0;
            int end = close == 0 ? -1 : name.indexOf(close, i + 1);
            if (end < 0) {
                rest.append(c);
                i++;
                continue;
            }
            String inside = name.substring(i + 1, end).trim();
            if (isYear(inside)) {
                out.year = inside;
            } else if (inside.length() <= 24 && hasLetter(inside)) {
                // "[4K HDR]" gives two marks; "(Director's Cut)" stays whole.
                String[] parts = plain(inside).split("[^\\p{L}\\p{N}]+");
                boolean known = false;
                for (String part : parts) {
                    if (part.isEmpty()) continue;
                    known = ANYWHERE.contains(part) || AT_EDGE.contains(part);
                    if (!known) break;
                }
                if (known) {
                    for (String part : parts) {
                        if (part.isEmpty()) continue;
                        if (ANYWHERE.contains(part)) marks.add(canonical(part, part));
                        else langs.add(part.toUpperCase(Locale.ROOT));
                    }
                } else {
                    marks.add(inside.toUpperCase(Locale.ROOT));
                }
            }
            rest.append(' ');
            i = end + 1;
        }

        // 2. Words, and whether a dash, a colon or a bar follows each of them.
        List<String> words = new ArrayList<>();
        List<Boolean> cut = new ArrayList<>();
        int n = rest.length();
        int p = 0;
        while (p < n) {
            while (p < n && !Character.isLetterOrDigit(rest.charAt(p))) p++;
            if (p >= n) break;
            int start = p;
            while (p < n && Character.isLetterOrDigit(rest.charAt(p))) p++;
            words.add(rest.substring(start, p));
            boolean separator = false;
            for (int q = p; q < n && !Character.isLetterOrDigit(rest.charAt(q)); q++) {
                char ch = rest.charAt(q);
                if (ch == '-' || ch == ':' || ch == '|' || ch == '/' || ch == '–' || ch == '—'
                        || ch == '•') {
                    separator = true;
                }
            }
            cut.add(separator);
        }

        // 3. Leading marks cut off from the title: "FR - ", "4K | ", "FR 4K - ".
        int from = 0;
        while (true) {
            int runEnd = -1;
            for (int k = from; k < words.size() && k < from + 3; k++) {
                if (!leadingMark(words.get(k))) break;
                if (cut.get(k)) {
                    runEnd = k;
                    break;
                }
            }
            if (runEnd < 0 || runEnd >= words.size() - 1) break;
            for (int k = from; k <= runEnd; k++) {
                String low = plain(words.get(k));
                if (ANYWHERE.contains(low)) marks.add(canonical(low, words.get(k)));
                else langs.add(words.get(k).toUpperCase(Locale.ROOT));
            }
            from = runEnd + 1;
        }

        // 4. Quality marks anywhere, then language marks at the very end.
        List<String> kept = new ArrayList<>();
        for (int k = from; k < words.size(); k++) {
            String low = plain(words.get(k));
            if (ANYWHERE.contains(low)) marks.add(canonical(low, words.get(k)));
            else kept.add(words.get(k));
        }
        while (kept.size() > 1) {
            String last = kept.get(kept.size() - 1);
            if (!AT_EDGE.contains(plain(last)) || !isUpper(last)) break;
            langs.add(last.toUpperCase(Locale.ROOT));
            kept.remove(kept.size() - 1);
        }
        if (kept.isEmpty()) kept = words;

        StringBuilder key = new StringBuilder();
        for (String w : kept) {
            if (key.length() > 0) key.append(' ');
            key.append(plain(w));
        }
        out.key = key.toString();
        List<String> stickers = new ArrayList<>();
        for (String mark : marks) {
            if (BADGES.contains(mark)) stickers.add(mark);
        }
        out.badge = join(stickers, 2);
        List<String> every = new ArrayList<>(langs);
        every.addAll(marks);
        out.label = join(every, 6);
        return out;
    }

    /** A word that can stand in front of a title as a mark: a known one, or two capitals ("NF", "AR"). */
    private static boolean leadingMark(String word) {
        String low = plain(word);
        if (ANYWHERE.contains(low)) return true;
        if (!isUpper(word)) return false;
        if (AT_EDGE.contains(low)) return true;
        return word.length() == 2 && Character.isLetter(word.charAt(0)) && Character.isLetter(word.charAt(1));
    }

    private static boolean isUpper(String word) {
        boolean letter = false;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (Character.isLowerCase(c)) return false;
            if (Character.isLetter(c)) letter = true;
        }
        return letter;
    }

    private static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) return true;
        }
        return false;
    }

    private static boolean isYear(String s) {
        if (s.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        }
        return s.startsWith("19") || s.startsWith("20");
    }

    private static String canonical(String low, String written) {
        if ("4k".equals(low) || "uhd".equals(low) || "2160p".equals(low)) return "4K";
        if ("1080p".equals(low)) return "FHD";
        if ("720p".equals(low)) return "HD";
        return written.toUpperCase(Locale.ROOT);
    }

    private static String join(List<String> parts, int max) {
        StringBuilder sb = new StringBuilder();
        List<String> done = new ArrayList<>();
        for (String part : parts) {
            if (done.contains(part)) continue;
            if (done.size() == max) break;
            done.add(part);
            if (sb.length() > 0) sb.append(" · ");
            sb.append(part);
        }
        return sb.toString();
    }

    /**
     * One entry per title, in the order of the list, until max titles are found. Among the
     * versions met on the way, one that is not 4K is preferred.
     */
    static List<Item> unique(List<Item> items, int max) {
        Map<String, Item> byTitle = new LinkedHashMap<>();
        for (Item it : items) {
            if (byTitle.size() >= max) break;
            Parsed parsed = of(it);
            String id = parsed.key.isEmpty() ? it.key() : parsed.key + "|" + parsed.year;
            Item first = byTitle.get(id);
            if (first == null || (Catalog.is4k(first.name) && !Catalog.is4k(it.name))) byTitle.put(id, it);
        }
        return new ArrayList<>(byTitle.values());
    }

    /**
     * Every version of the given film or series found in the list, the given one included.
     * The list must come from Catalog, where the search form of each name is ready.
     */
    static List<Item> versions(List<Item> all, Item item) {
        Parsed mine = of(item);
        List<Item> out = new ArrayList<>();
        if (mine.key.isEmpty()) {
            out.add(item);
            return out;
        }
        // Cheap test first: the longest word of the title has to be in the name.
        String probe = "";
        for (String word : mine.key.split(" ")) {
            if (word.length() > probe.length()) probe = word;
        }
        boolean found = false;
        for (Item it : all) {
            if (it.type != item.type) continue;
            if (it.id.equals(item.id)) {
                if (!found) out.add(item);
                found = true;
                continue;
            }
            String norm = it.norm != null ? it.norm : plain(it.name);
            if (!norm.contains(probe)) continue;
            if (mine.matches(of(it))) out.add(it);
        }
        if (!found) out.add(0, item);
        return out;
    }
}
