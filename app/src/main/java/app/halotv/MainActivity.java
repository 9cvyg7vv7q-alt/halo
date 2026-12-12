package app.halotv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Main screen: tabs on top, the focused title in large, shelves of cards below. */
public class MainActivity extends Activity implements CardsAdapter.Listener, RowsAdapter.Loader {
    private static final int TAB_HOME = 0;
    // TAB_LIVE..TAB_SERIES minus one give Item.LIVE, Item.VOD and Item.SERIES.
    private static final int TAB_LIVE = 1;
    private static final int TAB_VOD = 2;
    private static final int TAB_SERIES = 3;
    private static final int TAB_LIST = 4;
    private static final int TAB_SEARCH = 5;
    private static final int TAB_SETTINGS = 6;

    private static final String[] SECTION_NAMES = {"Accueil", "TV en direct", "Films", "Séries", "Ma liste"};
    private static final String HINT = "Flèches pour parcourir   •   OK pour ouvrir   •   "
            + "Appui long sur OK pour ajouter à Ma liste";

    private final TextView[] tabs = new TextView[7];
    private final LruCache<String, XtreamApi.Info> infoCache = new LruCache<>(150);
    private final List<Row> feedRows = new ArrayList<>();
    private final Runnable heroTask = new Runnable() {
        @Override
        public void run() {
            loadHeroDetails();
        }
    };

    private RecyclerView rowsView;
    private RowsAdapter adapter;
    private View hero;
    private TextView heroTitle;
    private TextView heroMeta;
    private TextView heroDesc;
    private TextView status;
    private ImageView backdrop;
    private View progress;

    private int current = TAB_HOME;
    private int generation;
    private Row resumeRow;
    private Row recentRow;
    private Row listRow;
    private String favStamp = "";
    private boolean hide4k;
    private boolean feedLoading;
    private Item heroItem;
    private long lastBack;
    private boolean firstResume = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!App.store().hasAccount()) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        rowsView = findViewById(R.id.rows);
        hero = findViewById(R.id.hero);
        heroTitle = findViewById(R.id.hero_title);
        heroMeta = findViewById(R.id.hero_meta);
        heroDesc = findViewById(R.id.hero_desc);
        status = findViewById(R.id.status);
        backdrop = findViewById(R.id.backdrop);
        progress = findViewById(R.id.progress);

        int[] ids = {R.id.tab_home, R.id.tab_live, R.id.tab_vod, R.id.tab_series, R.id.tab_list,
                R.id.tab_search, R.id.tab_settings};
        for (int i = 0; i < ids.length; i++) {
            final int tab = i;
            tabs[i] = findViewById(ids[i]);
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(tab);
                }
            });
            tabs[i].setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    return keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.getAction() == KeyEvent.ACTION_DOWN
                            && focusFirstCard();
                }
            });
        }

        adapter = new RowsAdapter(this, this);
        rowsView.setLayoutManager(Ui.rowsLayout(this));
        rowsView.setItemAnimator(null);
        rowsView.setAdapter(adapter);

        int start = App.store().lastTab();
        if (start < TAB_HOME || start > TAB_LIST) start = TAB_HOME;
        select(start);
        tabs[start].requestFocus();
        // Keeps the copy of the catalogue used by the search and by the versions up to date.
        Catalog.warm();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter == null) return;
        if (!App.store().hasAccount()) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        if (firstResume) {
            firstResume = false;
            return;
        }
        refreshLocalRows();
    }

    @Override
    protected void onDestroy() {
        App.main().removeCallbacks(heroTask);
        super.onDestroy();
    }

    // ---- sections ------------------------------------------------------

    private void select(int tab) {
        if (tab == TAB_SEARCH) {
            startActivity(new Intent(this, SearchActivity.class));
            return;
        }
        if (tab == TAB_SETTINGS) {
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        current = tab;
        App.store().setLastTab(tab);
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setTextColor(getColor(i == tab ? R.color.accent : R.color.text_dim));
        }
        loadSection();
    }

    private void loadSection() {
        final int gen = ++generation;
        final Store store = App.store();
        resumeRow = null;
        recentRow = null;
        listRow = null;
        feedRows.clear();
        favStamp = store.favoritesStamp();
        hide4k = store.hide4k();
        adapter.setRows(new ArrayList<Row>());
        heroItem = null;
        showHero(null);
        status.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);

        if (current == TAB_HOME) {
            adapter.setRows(homeRows());
            if (!store.feed().isEmpty() && HomeFeed.stale()) requestFeed();
            feature();
            return;
        }
        if (current == TAB_LIST) {
            List<Row> rows = listRows();
            adapter.setRows(rows);
            if (rows.isEmpty()) {
                showStatus("Ta liste est vide.\nFais un appui long sur OK sur une chaîne, un film "
                        + "ou une série pour l'ajouter.");
            }
            return;
        }

        final int type = current - 1;
        progress.setVisibility(View.VISIBLE);
        App.async(new App.Job<List<Category>>() {
            @Override
            public List<Category> run() throws Exception {
                return Catalog.categories(type);
            }
        }, new App.Done<List<Category>>() {
            @Override
            public void done(List<Category> cats, Exception error) {
                if (gen != generation || isDestroyed()) return;
                progress.setVisibility(View.GONE);
                if (error != null) {
                    showStatus("Impossible de charger le contenu : " + Ui.msg(error)
                            + ".\nAppuie sur OK sur l'onglet pour réessayer.");
                    return;
                }
                List<Row> rows = new ArrayList<>();
                if (type == Item.LIVE) {
                    List<Item> recent = store.recentChannels();
                    if (!recent.isEmpty()) {
                        recentRow = Row.ready("Chaînes récentes", Item.LIVE, recent);
                        rows.add(recentRow);
                    }
                } else {
                    List<Item> started = store.continueWatching(type);
                    if (!started.isEmpty()) {
                        resumeRow = Row.ready("Reprendre la lecture", type, started);
                        rows.add(resumeRow);
                    }
                }
                List<Item> favs = store.favorites(type);
                if (!favs.isEmpty()) {
                    rows.add(Row.ready(type == Item.LIVE ? "Chaînes favorites" : "Ma liste", type, favs));
                }
                if (cats.isEmpty()) rows.add(new Row("Tout le catalogue", type, null));
                for (Category c : cats) {
                    if (hide4k && Catalog.is4k(c.name)) continue;
                    rows.add(new Row(c.name, type, c.id));
                }
                adapter.setRows(rows);
            }
        });
    }

    /** Home: what is stored on the device first, then the shelves computed from the catalogue. */
    private List<Row> homeRows() {
        Store store = App.store();
        List<Row> rows = new ArrayList<>();
        List<Item> started = store.continueWatching(-1);
        if (!started.isEmpty()) {
            resumeRow = Row.ready("Reprendre la lecture", Item.VOD, started);
            rows.add(resumeRow);
        }
        List<Item> mine = myList();
        if (!mine.isEmpty()) {
            listRow = Row.ready("Ma liste", Item.VOD, mine);
            rows.add(listRow);
        }
        List<Item> recent = store.recentChannels();
        if (!recent.isEmpty()) {
            recentRow = Row.ready("Chaînes récentes", Item.LIVE, recent);
            rows.add(recentRow);
        }
        List<Item> channels = store.favorites(Item.LIVE);
        if (!channels.isEmpty()) rows.add(Row.ready("Chaînes favorites", Item.LIVE, channels));

        Map<String, List<Item>> stored = HomeFeed.cached();
        for (int i = 0; i < HomeFeed.KEYS.length; i++) {
            List<Item> list = stored.get(HomeFeed.KEYS[i]);
            Row row = list != null && !list.isEmpty()
                    ? Row.ready(HomeFeed.TITLES[i], HomeFeed.TYPES[i], list)
                    : new Row(HomeFeed.TITLES[i], HomeFeed.TYPES[i], null);
            row.feedKey = HomeFeed.KEYS[i];
            feedRows.add(row);
            rows.add(row);
        }
        return rows;
    }

    private List<Row> listRows() {
        List<Row> rows = new ArrayList<>();
        Store store = App.store();
        List<Item> started = store.continueWatching(-1);
        if (!started.isEmpty()) {
            resumeRow = Row.ready("Reprendre la lecture", Item.VOD, started);
            rows.add(resumeRow);
        }
        List<Item> live = store.favorites(Item.LIVE);
        if (!live.isEmpty()) rows.add(Row.ready("Chaînes favorites", Item.LIVE, live));
        List<Item> films = store.favorites(Item.VOD);
        if (!films.isEmpty()) rows.add(Row.ready("Films", Item.VOD, films));
        List<Item> series = store.favorites(Item.SERIES);
        if (!series.isEmpty()) rows.add(Row.ready("Séries", Item.SERIES, series));
        return rows;
    }

    private static List<Item> myList() {
        List<Item> mine = new ArrayList<>(App.store().favorites(Item.VOD));
        mine.addAll(App.store().favorites(Item.SERIES));
        return mine;
    }

    /** Downloads the catalogue in the background and fills the home shelves that depend on it. */
    private void requestFeed() {
        if (feedLoading) return;
        feedLoading = true;
        App.asyncCatalog(new App.Job<Map<String, List<Item>>>() {
            @Override
            public Map<String, List<Item>> run() throws Exception {
                return HomeFeed.refresh();
            }
        }, new App.Done<Map<String, List<Item>>>() {
            @Override
            public void done(Map<String, List<Item>> lists, Exception error) {
                feedLoading = false;
                if (isDestroyed() || current != TAB_HOME) return;
                for (Row row : feedRows) {
                    List<Item> list = lists == null ? null : lists.get(row.feedKey);
                    if (list != null) {
                        row.items = list;
                        row.state = Row.READY;
                    } else if (row.items == null) {
                        row.state = Row.ERROR;
                    }
                    adapter.rowChanged(row);
                }
                feature();
            }
        });
    }

    /** With nothing focused yet, puts a title forward on the home screen, like a billboard. */
    private void feature() {
        if (current != TAB_HOME || heroItem != null) return;
        Item pick = null;
        if (resumeRow != null && !resumeRow.items.isEmpty()) {
            pick = resumeRow.items.get(0);
        } else {
            for (Row row : feedRows) {
                if (row.items != null && !row.items.isEmpty()) {
                    pick = row.items.get(0);
                    break;
                }
            }
        }
        if (pick != null) showHero(pick);
    }

    /** After coming back from another screen: refresh what is stored on the device, in place when possible. */
    private void refreshLocalRows() {
        Store store = App.store();
        boolean showsResume = current != TAB_LIVE;
        boolean showsRecent = current == TAB_HOME || current == TAB_LIVE;
        int scope = current == TAB_VOD ? Item.VOD : current == TAB_SERIES ? Item.SERIES : -1;
        List<Item> started = showsResume ? store.continueWatching(scope) : Collections.<Item>emptyList();
        List<Item> recent = showsRecent ? store.recentChannels() : Collections.<Item>emptyList();

        boolean rebuild = store.hide4k() != hide4k
                || (showsResume && (resumeRow == null) != started.isEmpty())
                || (showsRecent && (recentRow == null) != recent.isEmpty())
                || ((current == TAB_HOME || current == TAB_LIST) && !store.favoritesStamp().equals(favStamp));
        if (rebuild) {
            loadSection();
            tabs[current].requestFocus();
            return;
        }
        if (resumeRow != null) {
            resumeRow.items = started;
            adapter.rowChanged(resumeRow);
        }
        if (recentRow != null) {
            recentRow.items = recent;
            adapter.rowChanged(recentRow);
        }
    }

    private boolean focusFirstCard() {
        RecyclerView.ViewHolder vh = rowsView.findViewHolderForAdapterPosition(0);
        if (!(vh instanceof RowsAdapter.Holder)) return false;
        RecyclerView list = ((RowsAdapter.Holder) vh).list;
        return list.getChildCount() > 0 && list.getChildAt(0).requestFocus();
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    // ---- shelves -------------------------------------------------------

    @Override
    public void load(final Row row) {
        row.state = Row.LOADING;
        if (row.feedKey != null) {
            requestFeed();
            return;
        }
        final int gen = generation;
        App.async(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                return Catalog.visible(App.api().items(row.type, row.categoryId, false));
            }
        }, new App.Done<List<Item>>() {
            @Override
            public void done(List<Item> items, Exception error) {
                if (gen != generation || isDestroyed()) return;
                if (error != null) {
                    row.state = Row.ERROR;
                } else {
                    row.items = items;
                    row.state = Row.READY;
                }
                adapter.rowChanged(row);
            }
        });
    }

    @Override
    public void onCardFocus(Row row, Item item, int position, RecyclerView list) {
        if (list != null) Ui.snapToStart(list, position);
        Ui.snapToStart(rowsView, adapter.indexOf(row));
        showHero(item);
    }

    @Override
    public void onCardClick(Row row, Item item, int position) {
        if (item == null) {
            if (row.state == Row.ERROR) {
                row.state = Row.IDLE;
                load(row);
                adapter.rowChanged(row);
            }
            return;
        }
        Nav.open(this, row, item, position);
    }

    @Override
    public boolean onCardLongClick(Row row, Item item) {
        Store store = App.store();
        if (row == resumeRow) {
            store.clearResume(item);
            Ui.toast(this, "Retiré de la reprise");
            refreshLocalRows();
            return true;
        }
        if (item.type == Item.EPISODE) return true;
        boolean added = store.toggleFavorite(item);
        Ui.toast(this, added ? "Ajouté à Ma liste" : "Retiré de Ma liste");
        favStamp = store.favoritesStamp();
        if (current == TAB_LIST) {
            loadSection();
            tabs[TAB_LIST].requestFocus();
        } else if (listRow != null && item.type != Item.LIVE) {
            listRow.items = myList();
            adapter.rowChanged(listRow);
        }
        return true;
    }

    // ---- large title at the top ----------------------------------------

    private void showHero(Item it) {
        heroItem = it;
        App.main().removeCallbacks(heroTask);
        if (it == null) {
            heroTitle.setText(SECTION_NAMES[current]);
            heroMeta.setText("");
            heroDesc.setText(HINT);
            Img.load(backdrop, null);
            hero.animate().cancel();
            hero.setAlpha(1f);
            return;
        }
        heroTitle.setText(it.title());
        heroMeta.setText(Ui.meta(it, null));
        heroDesc.setText(it.type == Item.EPISODE ? it.name : it.plot);
        Img.fade(backdrop, it.type == Item.LIVE ? null : it.backdrop);
        // A short fade makes the change of title soft instead of abrupt.
        hero.animate().cancel();
        hero.setAlpha(0.35f);
        hero.animate().alpha(1f).setDuration(160).start();
        // Wait until the focus settles before asking the server for more.
        if (it.type == Item.LIVE || it.type == Item.VOD) App.main().postDelayed(heroTask, 450);
    }

    private void loadHeroDetails() {
        final Item it = heroItem;
        if (it == null || isDestroyed()) return;
        if (it.type == Item.LIVE) {
            App.async(new App.Job<String[]>() {
                @Override
                public String[] run() throws Exception {
                    return App.api().nowNext(it.id);
                }
            }, new App.Done<String[]>() {
                @Override
                public void done(String[] guide, Exception error) {
                    if (heroItem != it || guide == null || isDestroyed()) return;
                    StringBuilder sb = new StringBuilder();
                    if (!guide[0].isEmpty()) sb.append("En ce moment : ").append(guide[0]);
                    if (!guide[1].isEmpty()) sb.append("\nEnsuite : ").append(guide[1]);
                    heroDesc.setText(sb.toString());
                }
            });
            return;
        }
        XtreamApi.Info cached = infoCache.get(it.id);
        if (cached != null) {
            applyInfo(it, cached);
            return;
        }
        App.async(new App.Job<XtreamApi.Info>() {
            @Override
            public XtreamApi.Info run() throws Exception {
                return App.api().vodInfo(it.id);
            }
        }, new App.Done<XtreamApi.Info>() {
            @Override
            public void done(XtreamApi.Info info, Exception error) {
                if (info == null || isDestroyed()) return;
                infoCache.put(it.id, info);
                if (heroItem == it) applyInfo(it, info);
            }
        });
    }

    private void applyInfo(Item it, XtreamApi.Info info) {
        heroMeta.setText(Ui.meta(it, info));
        heroDesc.setText(info.plot);
        if (!info.backdrop.isEmpty()) Img.fade(backdrop, info.backdrop);
    }

    // ---- back key ------------------------------------------------------

    @Override
    public void onBackPressed() {
        View focused = getCurrentFocus();
        boolean onTabs = false;
        for (TextView tab : tabs) {
            if (tab == focused) onTabs = true;
        }
        if (!onTabs) {
            rowsView.scrollToPosition(0);
            tabs[current].requestFocus();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastBack < 2500) {
            super.onBackPressed();
        } else {
            lastBack = now;
            Ui.toast(this, "Appuie encore sur Retour pour quitter");
        }
    }
}
