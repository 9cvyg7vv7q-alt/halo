package app.halotv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Page of a film (play, resume, add to list, more from the same category) or of a series
 * (continue where you stopped, seasons, episodes with picture and summary). When the server
 * holds several versions of the title (4K, VF, VOSTFR…), a button switches between them.
 */
public class DetailsActivity extends Activity implements CardsAdapter.Listener {
    private Item item;
    private XtreamApi.Info info;
    private boolean series;
    /** Raised at each change of version, so that late answers for the previous one are ignored. */
    private int generation;

    private TextView title;
    private TextView meta;
    private TextView plot;
    private TextView extra;
    private TextView play;
    private TextView resume;
    private TextView version;
    private TextView fav;
    private TextView status;
    private ImageView poster;
    private ImageView backdrop;

    // Versions of the same title
    private List<Item> versions = new ArrayList<>();
    private List<String> versionNames = new ArrayList<>();

    // Where to continue. "borrowed" = the position comes from another version of the title.
    private Item current;
    private boolean borrowed;
    private long filmPos;
    private long filmDur;

    // Series
    private SeasonRow seasons;
    private RecyclerView episodes;
    private EpisodesAdapter episodesAdapter;
    private int seasonIndex = -1;
    private Set<String> seen = new HashSet<>();

    // Films
    private TextView similarTitle;
    private RecyclerView similar;
    private CardsAdapter similarAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        item = Item.fromString(getIntent().getStringExtra("item"));
        if (item == null) {
            finish();
            return;
        }
        series = item.type == Item.SERIES;

        setContentView(R.layout.activity_details);
        title = findViewById(R.id.title);
        meta = findViewById(R.id.meta);
        plot = findViewById(R.id.plot);
        extra = findViewById(R.id.extra);
        play = findViewById(R.id.play);
        resume = findViewById(R.id.resume);
        version = findViewById(R.id.version);
        fav = findViewById(R.id.fav);
        status = findViewById(R.id.status);
        poster = findViewById(R.id.poster);
        backdrop = findViewById(R.id.backdrop);
        seasons = findViewById(R.id.seasons);
        similarTitle = findViewById(R.id.similar_title);
        similar = findViewById(R.id.similar);
        TextView external = findViewById(R.id.external);
        View seasonsScroll = findViewById(R.id.seasons_scroll);
        View episodesFrame = findViewById(R.id.episodes_frame);
        episodes = findViewById(R.id.episodes);

        external.setVisibility(series ? View.GONE : View.VISIBLE);
        seasonsScroll.setVisibility(series ? View.VISIBLE : View.GONE);
        episodesFrame.setVisibility(series ? View.VISIBLE : View.GONE);

        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playMain();
            }
        });
        resume.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Films only: from the beginning.
                Nav.play(DetailsActivity.this, Collections.singletonList(item), 0, false);
            }
        });
        version.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseVersion();
            }
        });
        fav.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                App.store().toggleFavorite(item);
                updateFav();
            }
        });
        external.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openExternal();
            }
        });

        if (series) {
            watchSeasonFocus();
            // A smaller poster leaves room for the episodes.
            ViewGroup.LayoutParams lp = poster.getLayoutParams();
            lp.width = Ui.dp(this, 110);
            lp.height = Ui.dp(this, 165);
            poster.setLayoutParams(lp);
            title.setMaxLines(1);
            plot.setMaxLines(3);
            episodes.setLayoutManager(new LinearLayoutManager(this));
            episodes.setItemAnimator(null);
            episodesAdapter = new EpisodesAdapter();
            episodes.setAdapter(episodesAdapter);
        } else {
            similar.setLayoutManager(new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));
            similar.setItemAnimator(null);
            similarAdapter = new CardsAdapter(this);
            similar.setAdapter(similarAdapter);
            loadSimilar();
        }
        showHeader();
        play.requestFocus();
        load();
        loadVersions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item == null) return;
        refreshResume();
    }

    /** Title, picture and texts of the version on screen, before the server gives more. */
    private void showHeader() {
        title.setText(item.name);
        meta.setText(Ui.meta(item, null));
        plot.setText(item.plot);
        extra.setVisibility(View.GONE);
        Img.load(poster, item.icon);
        Img.fade(backdrop, item.backdrop);
        updateFav();
    }

    private void updateFav() {
        fav.setText(App.store().isFavorite(item) ? "✓  Dans ma liste" : "+  Ma liste");
    }

    // ---- where to continue ---------------------------------------------

    /** Reads again what is stored on the device: called on arrival and when coming back from the player. */
    private void refreshResume() {
        Store store = App.store();
        borrowed = false;
        if (series) {
            seen = store.seenKeys();
            current = store.resumeForSeries(item.id);
            if (current == null) borrow();
            if (episodesAdapter != null) episodesAdapter.notifyDataSetChanged();
        } else {
            filmPos = store.resumePos(item);
            filmDur = 0;
            if (filmPos <= 0) {
                Item other = store.resumeForTitle(Item.VOD, Titles.of(item));
                if (other != null && other.resumePos > 0) {
                    filmPos = other.resumePos;
                    filmDur = other.duration;
                    borrowed = true;
                }
            }
        }
        updatePlay();
    }

    /**
     * Nothing to continue in this version of the series: look at the other versions, and point
     * at the same episode here. Needs the episodes, so it is called again once they are loaded.
     */
    private void borrow() {
        if (info == null) return;
        Item other = App.store().resumeForTitle(Item.EPISODE, Titles.of(item));
        if (other == null) return;
        for (Item e : allEpisodes()) {
            if (e.season == other.season && e.episode == other.episode) {
                e.resumePos = other.resumePos;
                e.duration = other.duration;
                current = e;
                borrowed = true;
                return;
            }
        }
    }

    private void updatePlay() {
        if (series) {
            resume.setVisibility(View.GONE);
            if (current == null) {
                play.setText("▶  Lecture");
            } else {
                play.setText("▶  " + (current.resumePos > 0 ? "Reprendre" : "Lire")
                        + " S" + current.season + " E" + current.episode);
            }
            return;
        }
        play.setText(filmPos > 0 ? "▶  Reprendre à " + Ui.time(filmPos) : "▶  Lecture");
        resume.setText("Lire du début");
        resume.setVisibility(filmPos > 0 ? View.VISIBLE : View.GONE);
    }

    private void playMain() {
        if (!series) {
            // A position taken from another version is written under this one, where the player looks.
            if (borrowed && filmPos > 0) App.store().saveResume(item, filmPos, filmDur);
            Nav.play(this, Collections.singletonList(item), 0, filmPos > 0);
            return;
        }
        List<Item> all = allEpisodes();
        if (all.isEmpty()) {
            Ui.toast(this, "Chargement des épisodes…");
            return;
        }
        playEpisode(all, current == null ? 0 : Math.max(0, indexOf(all, current)));
    }

    private void playEpisode(List<Item> all, int index) {
        Item episode = all.get(index);
        if (borrowed && current != null && current.id.equals(episode.id)) {
            App.store().saveResume(episode, current.resumePos, current.duration);
        }
        Nav.play(this, all, index, true);
    }

    // ---- details from the server ---------------------------------------

    private void load() {
        final int gen = generation;
        final Item target = item;
        if (series) showStatus("Chargement des épisodes…");
        App.async(new App.Job<XtreamApi.Info>() {
            @Override
            public XtreamApi.Info run() throws Exception {
                return series ? App.api().seriesInfo(target) : App.api().vodInfo(target.id);
            }
        }, new App.Done<XtreamApi.Info>() {
            @Override
            public void done(XtreamApi.Info result, Exception error) {
                if (isDestroyed() || gen != generation) return;
                status.setVisibility(View.GONE);
                if (error != null) {
                    if (series) showStatus("Impossible de charger les épisodes : " + Ui.msg(error) + ".");
                    return;
                }
                info = result;
                apply();
            }
        });
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void apply() {
        meta.setText(Ui.meta(item, info));
        if (!info.plot.isEmpty()) plot.setText(info.plot);
        if (!info.backdrop.isEmpty()) Img.fade(backdrop, info.backdrop);
        if (item.icon.isEmpty() && !info.cover.isEmpty()) Img.load(poster, info.cover);

        StringBuilder people = new StringBuilder();
        if (!info.director.isEmpty()) people.append("Réalisation : ").append(info.director);
        if (!info.cast.isEmpty()) {
            if (people.length() > 0) people.append("   •   ");
            people.append("Avec : ").append(info.cast);
        }
        extra.setText(people.toString());
        extra.setVisibility(people.length() > 0 ? View.VISIBLE : View.GONE);

        if (series) {
            if (current == null) {
                borrow();
                updatePlay();
            }
            buildSeasons();
        }
    }

    // ---- versions of the same title ------------------------------------

    /** Looks in the whole catalogue for the same title under other names (4K, VF, VOSTFR…). */
    private void loadVersions() {
        final Item target = item;
        final List<String> names = new ArrayList<>();
        final Item[] twin = new Item[1];
        App.asyncCatalog(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                List<Item> all = Catalog.visible(Catalog.all(target.type));
                List<Item> found = Titles.versions(all, target);
                if (found.size() > 1) {
                    Map<String, String> categories = Catalog.categoryNames(target.type);
                    for (Item v : found) names.add(versionName(v, categories.get(v.categoryId), names));
                }
                for (Item it : all) {
                    if (it.id.equals(target.id)) {
                        twin[0] = it;
                        break;
                    }
                }
                return found;
            }
        }, new App.Done<List<Item>>() {
            @Override
            public void done(List<Item> found, Exception error) {
                if (isDestroyed() || found == null || !versions.isEmpty()) return;
                // The catalogue may know more about this title than the card that led here.
                if (twin[0] != null && item == target) {
                    if (target.categoryId.isEmpty()) target.categoryId = twin[0].categoryId;
                    if (target.backdrop.isEmpty()) target.backdrop = twin[0].backdrop;
                    if (target.year.isEmpty()) target.year = twin[0].year;
                    if (target.genre.isEmpty()) target.genre = twin[0].genre;
                    if (target.rating.isEmpty()) target.rating = twin[0].rating;
                    if (info == null) {
                        meta.setText(Ui.meta(item, null));
                        if (!item.backdrop.isEmpty()) Img.fade(backdrop, item.backdrop);
                    }
                }
                if (found.size() < 2) return;
                versions = found;
                versionNames = names;
                version.setVisibility(View.VISIBLE);
                updateVersion();
            }
        });
    }

    /** "VOSTFR · 4K   •   Séries Netflix", made different from the names already given. */
    private static String versionName(Item v, String category, List<String> taken) {
        String marks = Titles.of(v).label;
        String name;
        if (category == null || category.isEmpty()) name = marks.isEmpty() ? v.name : marks;
        else name = marks.isEmpty() ? category : marks + "   •   " + category;
        String unique = name;
        for (int n = 2; taken.contains(unique); n++) unique = name + "  (" + n + ")";
        return unique;
    }

    private int versionIndex() {
        for (int i = 0; i < versions.size(); i++) {
            if (versions.get(i).id.equals(item.id)) return i;
        }
        return -1;
    }

    private void updateVersion() {
        int i = versionIndex();
        String marks = Titles.of(item).label;
        String name = !marks.isEmpty() ? marks : i >= 0 && i < versionNames.size() ? versionNames.get(i) : "";
        if (name.length() > 26) name = name.substring(0, 25) + "…";
        version.setText(name.isEmpty() ? "Versions (" + versions.size() + ")"
                : "Version : " + name + "  (" + versions.size() + ")");
    }

    private void chooseVersion() {
        if (versions.size() < 2 || versionNames.size() != versions.size()) return;
        new AlertDialog.Builder(this)
                .setTitle("Versions disponibles")
                .setSingleChoiceItems(versionNames.toArray(new String[0]), versionIndex(),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                Item chosen = versions.get(which);
                                if (!chosen.id.equals(item.id)) switchTo(chosen);
                            }
                        })
                .show();
    }

    /** Shows another version of the same title on this page. */
    private void switchTo(Item chosen) {
        generation++;
        item = chosen;
        info = null;
        current = null;
        seasonIndex = -1;
        showHeader();
        updateVersion();
        if (series) {
            seasons.removeAllViews();
            seasons.selected = -1;
            episodesAdapter.set(new ArrayList<Item>());
        }
        refreshResume();
        load();
        play.requestFocus();
    }

    // ---- series --------------------------------------------------------

    private List<Item> allEpisodes() {
        List<Item> all = new ArrayList<>();
        if (info != null) {
            for (XtreamApi.Season s : info.seasons) all.addAll(s.episodes);
        }
        return all;
    }

    private static int indexOf(List<Item> list, Item episode) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(episode.id)) return i;
        }
        return -1;
    }

    private void buildSeasons() {
        seasons.removeAllViews();
        if (info.seasons.isEmpty()) {
            showStatus("Aucun épisode disponible.");
            return;
        }
        int start = 0;
        for (int i = 0; i < info.seasons.size(); i++) {
            final int index = i;
            XtreamApi.Season season = info.seasons.get(i);
            if (current != null && indexOf(season.episodes, current) >= 0) start = i;
            TextView chip = (TextView) getLayoutInflater().inflate(R.layout.chip, seasons, false);
            chip.setText("Saison " + season.number);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSeason(index);
                }
            });
            chip.setTag(index);
            seasons.addView(chip);
        }
        selectSeason(start);
    }

    /** Left and right among the season buttons change the season shown. */
    private void watchSeasonFocus() {
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener(
                new ViewTreeObserver.OnGlobalFocusChangeListener() {
                    @Override
                    public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                        if (newFocus == null || newFocus.getParent() != seasons) return;
                        if (oldFocus != null && oldFocus.getParent() == seasons) {
                            selectSeason((Integer) newFocus.getTag());
                        }
                    }
                });
    }

    private void selectSeason(int index) {
        if (index == seasonIndex || info == null || index >= info.seasons.size()) return;
        seasonIndex = index;
        seasons.selected = index;
        for (int i = 0; i < seasons.getChildCount(); i++) {
            ((TextView) seasons.getChildAt(i)).setTextColor(
                    getColor(i == index ? R.color.accent : R.color.text_dim));
        }
        List<Item> list = info.seasons.get(index).episodes;
        episodesAdapter.set(list);
        // Open the season on the episode to continue, or on its first episode.
        int at = current == null ? -1 : indexOf(list, current);
        episodes.scrollToPosition(Math.max(0, at));
    }

    private final class EpisodesAdapter extends RecyclerView.Adapter<EpisodeHolder> {
        private List<Item> list = new ArrayList<>();

        void set(List<Item> episodes) {
            list = episodes;
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        @Override
        public EpisodeHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            final EpisodeHolder h = new EpisodeHolder(getLayoutInflater().inflate(R.layout.episode, parent, false));
            // From the first episode, up goes straight to the season shown.
            h.itemView.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (keyCode != KeyEvent.KEYCODE_DPAD_UP || h.getBindingAdapterPosition() != 0) return false;
                    if (event.getAction() == KeyEvent.ACTION_DOWN) seasons.focusShown();
                    return true;
                }
            });
            h.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p == RecyclerView.NO_POSITION) return;
                    List<Item> all = allEpisodes();
                    int index = indexOf(all, list.get(p));
                    if (index >= 0) playEpisode(all, index);
                }
            });
            return h;
        }

        @Override
        public void onBindViewHolder(EpisodeHolder h, int position) {
            Item e = list.get(position);
            boolean isCurrent = current != null && current.id.equals(e.id);
            h.title.setText(e.episode + ".  " + (e.name.isEmpty() ? "Épisode " + e.episode : e.name));
            Img.load(h.image, e.backdrop);

            List<String> parts = new ArrayList<>();
            if (!e.sub.isEmpty()) parts.add(e.sub);
            if (isCurrent && current.resumePos > 0) parts.add("Reprise à " + Ui.time(current.resumePos));
            else if (isCurrent) parts.add("À suivre");
            else if (Store.isSeen(seen, e)) parts.add("✓ Vu");
            h.sub.setText(android.text.TextUtils.join("   •   ", parts));
            h.sub.setVisibility(parts.isEmpty() ? View.GONE : View.VISIBLE);

            h.plot.setText(e.plot);
            h.plot.setVisibility(e.plot.isEmpty() ? View.GONE : View.VISIBLE);

            if (isCurrent && current.duration > 0 && current.resumePos > 0) {
                h.progress.setVisibility(View.VISIBLE);
                h.progress.setProgress((int) (current.resumePos * 1000 / current.duration));
            } else {
                h.progress.setVisibility(View.GONE);
            }
        }
    }

    private static final class EpisodeHolder extends RecyclerView.ViewHolder {
        final ImageView image;
        final ProgressBar progress;
        final TextView title;
        final TextView sub;
        final TextView plot;

        EpisodeHolder(View v) {
            super(v);
            image = v.findViewById(R.id.episode_image);
            progress = v.findViewById(R.id.episode_progress);
            title = v.findViewById(R.id.episode_title);
            sub = v.findViewById(R.id.episode_sub);
            plot = v.findViewById(R.id.episode_plot);
        }
    }

    // ---- films ---------------------------------------------------------

    private void loadSimilar() {
        if (item.categoryId.isEmpty()) return;
        final Item target = item;
        final Row row = new Row("", Item.VOD, target.categoryId);
        App.async(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                List<Item> out = new ArrayList<>();
                for (Item it : Catalog.visible(App.api().items(Item.VOD, target.categoryId, false))) {
                    if (!it.id.equals(target.id)) out.add(it);
                }
                return out;
            }
        }, new App.Done<List<Item>>() {
            @Override
            public void done(List<Item> items, Exception error) {
                if (isDestroyed() || items == null || items.isEmpty()) return;
                row.items = items;
                row.state = Row.READY;
                similarAdapter.setRow(row);
                similarTitle.setVisibility(View.VISIBLE);
                similar.setVisibility(View.VISIBLE);
            }
        });
    }

    @Override
    public void onCardFocus(Row row, Item card, int position, RecyclerView list) {
        if (list != null) Ui.snapToStart(list, position);
    }

    @Override
    public void onCardClick(Row row, Item card, int position) {
        if (card != null) Nav.open(this, row, card, position);
    }

    @Override
    public boolean onCardLongClick(Row row, Item card) {
        boolean added = App.store().toggleFavorite(card);
        Ui.toast(this, added ? "Ajouté à Ma liste" : "Retiré de Ma liste");
        return true;
    }

    private void openExternal() {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.parse(App.api().streamUrl(item, App.store().liveFormat())), "video/*");
        i.putExtra("title", item.name);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Ui.toast(this, "Aucun lecteur externe installé (VLC par exemple)");
        }
    }
}
