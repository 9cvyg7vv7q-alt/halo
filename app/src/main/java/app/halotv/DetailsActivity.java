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
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Page of a film (play, resume, add to list) or of a series (seasons and episodes). */
public class DetailsActivity extends Activity {
    private Item item;
    private XtreamApi.Info info;
    private boolean series;

    private TextView meta;
    private TextView plot;
    private TextView extra;
    private TextView play;
    private TextView resume;
    private TextView fav;
    private TextView external;
    private TextView status;
    private ImageView poster;
    private ImageView backdrop;
    private LinearLayout seasons;
    private EpisodesAdapter episodesAdapter;
    private int seasonIndex = -1;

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
        external = findViewById(R.id.external);
        status = findViewById(R.id.status);
        poster = findViewById(R.id.poster);
        backdrop = findViewById(R.id.backdrop);
        seasons = findViewById(R.id.seasons);
        View seasonsScroll = findViewById(R.id.seasons_scroll);
        RecyclerView episodes = findViewById(R.id.episodes);

        title.setText(item.name);
        meta.setText(Ui.meta(item, null));
        plot.setText(item.plot);
        Img.load(poster, item.icon);
        Img.load(backdrop, item.backdrop);

        play.setVisibility(series ? View.GONE : View.VISIBLE);
        external.setVisibility(series ? View.GONE : View.VISIBLE);
        resume.setVisibility(View.GONE);
        seasonsScroll.setVisibility(series ? View.VISIBLE : View.GONE);
        episodes.setVisibility(series ? View.VISIBLE : View.GONE);
        if (series) plot.setMaxLines(3);

        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Nav.play(DetailsActivity.this, Collections.singletonList(item), 0, false);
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
            episodes.setLayoutManager(new LinearLayoutManager(this));
            episodes.setItemAnimator(null);
            episodesAdapter = new EpisodesAdapter();
            episodes.setAdapter(episodesAdapter);
            fav.requestFocus();
        } else {
            play.requestFocus();
        }
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item == null) return;
        if (!series) {
            long pos = App.store().resumePos(item);
            resume.setVisibility(pos > 0 ? View.VISIBLE : View.GONE);
            resume.setText("Reprendre à " + Ui.time(pos));
        }
        if (episodesAdapter != null) episodesAdapter.notifyDataSetChanged();
    }

    private void updateFav() {
        fav.setText(App.store().isFavorite(item) ? "✓  Dans ma liste" : "+  Ma liste");
    }

    private void load() {
        status.setText("Chargement…");
        App.async(new App.Job<XtreamApi.Info>() {
            @Override
            public XtreamApi.Info run() throws Exception {
                return series ? App.api().seriesInfo(item) : App.api().vodInfo(item.id);
            }
        }, new App.Done<XtreamApi.Info>() {
            @Override
            public void done(XtreamApi.Info result, Exception error) {
                if (isDestroyed()) return;
                if (error != null) {
                    status.setText(series ? "Impossible de charger les épisodes : " + Ui.msg(error) + "." : "");
                    return;
                }
                status.setText("");
                info = result;
                apply();
            }
        });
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

    private void buildSeasons() {
        seasons.removeAllViews();
        if (info.seasons.isEmpty()) {
            status.setText("Aucun épisode disponible.");
            return;
        }
        for (int i = 0; i < info.seasons.size(); i++) {
            final int index = i;
            TextView chip = (TextView) getLayoutInflater().inflate(R.layout.chip, seasons, false);
            chip.setText("Saison " + info.seasons.get(i).number);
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
        selectSeason(0);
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
                    if (p != RecyclerView.NO_POSITION) Nav.play(DetailsActivity.this, list, p, true);
                }
            });
            return h;
        }

        @Override
        public void onBindViewHolder(EpisodeHolder h, int position) {
            Item e = list.get(position);
            h.title.setText(e.episode + ".  " + (e.name.isEmpty() ? "Épisode " + e.episode : e.name));
            String sub = e.sub;
            long pos = App.store().resumePos(e);
            if (pos > 0) sub = (sub.isEmpty() ? "" : sub + "   •   ") + "Reprise à " + Ui.time(pos);
            h.sub.setText(sub);
            h.sub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private static final class EpisodeHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView sub;

        EpisodeHolder(View v) {
            super(v);
            title = v.findViewById(R.id.episode_title);
            sub = v.findViewById(R.id.episode_sub);
        }
    }
}
