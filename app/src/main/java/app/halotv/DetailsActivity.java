package app.halotv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.Set;

/**
 * Page of a film (play, resume, add to list, more from the same category) or of a series
 * (continue where you stopped, seasons, episodes with picture and summary).
 */
public class DetailsActivity extends Activity implements CardsAdapter.Listener {
    private Item item;
    private XtreamApi.Info info;
    private boolean series;

    private TextView meta;
    private TextView plot;
    private TextView extra;
    private TextView play;
    private TextView resume;
    private TextView fav;
    private TextView status;
    private ImageView poster;
    private ImageView backdrop;

    // Series
    private LinearLayout seasons;
    private EpisodesAdapter episodesAdapter;
    private int seasonIndex = -1;
    private Item current;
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
        TextView title = findViewById(R.id.title);
        meta = findViewById(R.id.meta);
        plot = findViewById(R.id.plot);
        extra = findViewById(R.id.extra);
        play = findViewById(R.id.play);
        resume = findViewById(R.id.resume);
        fav = findViewById(R.id.fav);
        status = findViewById(R.id.status);
        poster = findViewById(R.id.poster);
        backdrop = findViewById(R.id.backdrop);
        seasons = findViewById(R.id.seasons);
        similarTitle = findViewById(R.id.similar_title);
        similar = findViewById(R.id.similar);
        TextView external = findViewById(R.id.external);
        View seasonsScroll = findViewById(R.id.seasons_scroll);
        RecyclerView episodes = findViewById(R.id.episodes);

        title.setText(item.name);
        meta.setText(Ui.meta(item, null));
        plot.setText(item.plot);
        Img.load(poster, item.icon);
        Img.load(backdrop, item.backdrop);

        external.setVisibility(series ? View.GONE : View.VISIBLE);
        seasonsScroll.setVisibility(series ? View.VISIBLE : View.GONE);
        episodes.setVisibility(series ? View.VISIBLE : View.GONE);

        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playMain();
            }
        });
        resume.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Nav.play(DetailsActivity.this, Collections.singletonList(item), 0, true);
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
        updateFav();

        if (series) {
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
        play.requestFocus();
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item == null) return;
        Store store = App.store();
        if (series) {
            seen = store.seenKeys();
            current = store.resumeForSeries(item.id);
            if (episodesAdapter != null) episodesAdapter.notifyDataSetChanged();
        }
        updatePlay();
    }

    private void updateFav() {
        fav.setText(App.store().isFavorite(item) ? "✓  Dans ma liste" : "+  Ma liste");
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
        long pos = App.store().resumePos(item);
        play.setText(pos > 0 ? "▶  Lire du début" : "▶  Lecture");
        resume.setVisibility(pos > 0 ? View.VISIBLE : View.GONE);
        resume.setText("Reprendre à " + Ui.time(pos));
    }

    private void playMain() {
        if (!series) {
            Nav.play(this, Collections.singletonList(item), 0, false);
            return;
        }
        List<Item> all = allEpisodes();
        if (all.isEmpty()) {
            if (current != null) Nav.play(this, Collections.singletonList(current), 0, true);
            else Ui.toast(this, "Chargement des épisodes…");
            return;
        }
        Nav.play(this, all, current == null ? 0 : Math.max(0, indexOf(all, current)), true);
    }

    private void load() {
        if (series) showStatus("Chargement des épisodes…");
        App.async(new App.Job<XtreamApi.Info>() {
            @Override
            public XtreamApi.Info run() throws Exception {
                return series ? App.api().seriesInfo(item) : App.api().vodInfo(item.id);
            }
        }, new App.Done<XtreamApi.Info>() {
            @Override
            public void done(XtreamApi.Info result, Exception error) {
                if (isDestroyed()) return;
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
        if (!info.backdrop.isEmpty()) Img.load(backdrop, info.backdrop);
        if (item.icon.isEmpty() && !info.cover.isEmpty()) Img.load(poster, info.cover);

        StringBuilder people = new StringBuilder();
        if (!info.director.isEmpty()) people.append("Réalisation : ").append(info.director);
        if (!info.cast.isEmpty()) {
            if (people.length() > 0) people.append("   •   ");
            people.append("Avec : ").append(info.cast);
        }
        extra.setText(people.toString());
        extra.setVisibility(people.length() > 0 ? View.VISIBLE : View.GONE);

        if (series) buildSeasons();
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
            chip.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) selectSeason(index);
                }
            });
            seasons.addView(chip);
        }
        selectSeason(start);
    }

    private void selectSeason(int index) {
        if (index == seasonIndex) return;
        seasonIndex = index;
        for (int i = 0; i < seasons.getChildCount(); i++) {
            ((TextView) seasons.getChildAt(i)).setTextColor(
                    getColor(i == index ? R.color.accent : R.color.text_dim));
        }
        episodesAdapter.set(info.seasons.get(index).episodes);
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
            h.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p == RecyclerView.NO_POSITION) return;
                    List<Item> all = allEpisodes();
                    Nav.play(DetailsActivity.this, all, Math.max(0, indexOf(all, list.get(p))), true);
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
            else if (seen.contains(e.key())) parts.add("✓ Vu");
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
        final Row row = new Row("", Item.VOD, item.categoryId);
        App.async(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                List<Item> out = new ArrayList<>();
                for (Item it : Catalog.visible(App.api().items(Item.VOD, item.categoryId, false))) {
                    if (!it.id.equals(item.id)) out.add(it);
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
