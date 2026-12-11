package app.halotv;

import android.content.Context;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class Ui {
    private Ui() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static void toast(Context c, String message) {
        Toast.makeText(c, message, Toast.LENGTH_SHORT).show();
    }

    /** Grows the focused card a little and lifts it above its neighbours. */
    static void focusScale(View v, boolean focused) {
        float scale = focused ? 1.08f : 1f;
        v.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
        v.setTranslationZ(focused ? 10f : 0f);
    }

    /** Scrolls so that the given position sits at the start of the list, like a TV shelf. */
    static void snapToStart(RecyclerView list, int position) {
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (lm == null || position < 0) return;
        LinearSmoothScroller scroller = new LinearSmoothScroller(list.getContext()) {
            @Override
            protected int getHorizontalSnapPreference() {
                return SNAP_TO_START;
            }

            @Override
            protected int getVerticalSnapPreference() {
                return SNAP_TO_START;
            }

            @Override
            protected float calculateSpeedPerPixel(DisplayMetrics metrics) {
                return 45f / metrics.densityDpi;
            }
        };
        scroller.setTargetPosition(position);
        lm.startSmoothScroll(scroller);
    }

    /**
     * Vertical layout that also keeps the shelves just above and below the
     * screen laid out, so the D-pad always finds a card to move to.
     */
    static LinearLayoutManager rowsLayout(Context c) {
        final int extra = dp(c, 300);
        return new LinearLayoutManager(c, RecyclerView.VERTICAL, false) {
            @Override
            protected void calculateExtraLayoutSpace(RecyclerView.State state, int[] extraLayoutSpace) {
                extraLayoutSpace[0] = extra;
                extraLayoutSpace[1] = extra;
            }
        };
    }

    /** 3725000 becomes "1:02:05". */
    static String time(long ms) {
        long total = Math.max(0, ms) / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    /** A short French sentence for the most common failures. */
    static String msg(Exception e) {
        if (e instanceof UnknownHostException) return "serveur introuvable (adresse ou connexion Internet)";
        if (e instanceof SocketTimeoutException) return "le serveur ne répond pas";
        if (e instanceof ConnectException) return "connexion refusée par le serveur";
        if (e instanceof JSONException) return "réponse inattendue du serveur";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    /** "2021   •   Action   •   1:52:00   •   ★ 7.4" */
    static String meta(Item it, XtreamApi.Info info) {
        List<String> parts = new ArrayList<>();
        if (it.type == Item.LIVE) parts.add("TV en direct");
        String year = info != null && !info.year.isEmpty() ? info.year : it.year;
        String genre = info != null && !info.genre.isEmpty() ? info.genre : it.genre;
        String rating = info != null && !info.rating.isEmpty() ? info.rating : it.rating;
        if (!year.isEmpty()) parts.add(year);
        if (!genre.isEmpty()) parts.add(genre);
        if (info != null && !info.duration.isEmpty()) parts.add(info.duration);
        if (it.type == Item.EPISODE && !it.sub.isEmpty()) parts.add(it.sub);
        try {
            double r = Double.parseDouble(rating.trim().replace(',', '.'));
            if (r > 0) parts.add("★ " + (Math.round(r * 10) / 10.0));
        } catch (NumberFormatException ignored) {
            // No usable rating.
        }
        return TextUtils.join("   •   ", parts);
    }
}
