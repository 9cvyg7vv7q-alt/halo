package app.halotv;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Search across channels, films and series, updated while typing.
 * Xtream servers have no search of their own, so the app looks in its copy of the whole
 * catalogue: Catalog keeps that copy on the device and renews it in the background.
 */
public class SearchActivity extends Activity implements CardsAdapter.Listener, RowsAdapter.Loader {
    private static final int MAX_PER_KIND = 120;
    private static final long TYPING_PAUSE_MS = 250;

    private final Runnable task = new Runnable() {
        @Override
        public void run() {
            search();
        }
    };

    private EditText input;
    private TextView status;
    private RecyclerView rowsView;
    private RowsAdapter adapter;
    private List<Item> catalog;
    private boolean loading;
    private int generation;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        input = findViewById(R.id.input);
        status = findViewById(R.id.status);
        rowsView = findViewById(R.id.rows);

        adapter = new RowsAdapter(this, this);
        rowsView.setLayoutManager(Ui.rowsLayout(this));
        rowsView.setItemAnimator(null);
        rowsView.setAdapter(adapter);

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                App.main().removeCallbacks(task);
                App.main().postDelayed(task, TYPING_PAUSE_MS);
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                App.main().removeCallbacks(task);
                search();
                return false;
            }
        });
        input.requestFocus();
        // Get the catalogue ready while the user is still typing.
        loadCatalog();
        search();
    }

    @Override
    protected void onDestroy() {
        App.main().removeCallbacks(task);
        super.onDestroy();
    }

    private void loadCatalog() {
        if (loading || catalog != null) return;
        loading = true;
        App.asyncCatalog(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                return wholeCatalog();
            }
        }, new App.Done<List<Item>>() {
            @Override
            public void done(List<Item> all, Exception error) {
                loading = false;
                if (isDestroyed()) return;
                if (error != null) {
                    status.setText("Chargement du catalogue impossible : " + Ui.msg(error)
                            + ". Modifie le texte pour réessayer.");
                    return;
                }
                catalog = all;
                search();
            }
        });
    }

    /** Channels, films and series in one list, without the 4K titles when they are hidden. */
    private static List<Item> wholeCatalog() throws Exception {
        List<Item> all = new ArrayList<>();
        Exception last = null;
        int loaded = 0;
        for (int type = Item.LIVE; type <= Item.SERIES; type++) {
            try {
                all.addAll(Catalog.visible(Catalog.all(type)));
                loaded++;
            } catch (Exception e) {
                last = e;
            }
        }
        if (loaded == 0 && last != null) throw last;
        return all;
    }

    private void search() {
        if (isDestroyed()) return;
        final String query = Titles.plain(input.getText().toString());
        final int gen = ++generation;
        if (query.length() < 2) {
            adapter.setRows(new ArrayList<Row>());
            status.setText("Tape au moins 2 lettres : les résultats s'affichent au fur et à mesure."
                    + (catalog == null ? "\nPréparation du catalogue… (plus long la toute première fois)" : ""));
            return;
        }
        if (catalog == null) {
            if (!loading) loadCatalog();
            status.setText("Préparation du catalogue… (plus long la toute première fois)");
            return;
        }
        final List<Item> source = catalog;
        App.async(new App.Job<List<Row>>() {
            @Override
            public List<Row> run() {
                return find(source, query, MAX_PER_KIND);
            }
        }, new App.Done<List<Row>>() {
            @Override
            public void done(List<Row> rows, Exception error) {
                if (isDestroyed() || gen != generation || rows == null) return;
                adapter.setRows(rows);
                status.setText(rows.isEmpty() ? "Aucun résultat." : "");
            }
        });
    }

    /**
     * The items whose name holds every word of the query, as one shelf per kind. Names that
     * start with the query come first, then those where a word starts with it. Films and
     * series that exist in several versions show once; their page offers the versions.
     */
    static List<Row> find(List<Item> catalog, String query, int max) {
        String[] words = query.split("\\s+");
        String wordStart = " " + query;
        // [kind][rank]
        @SuppressWarnings("unchecked")
        List<Item>[][] hits = new List[3][3];
        for (int kind = 0; kind < 3; kind++) {
            for (int rank = 0; rank < 3; rank++) hits[kind][rank] = new ArrayList<>();
        }
        for (Item it : catalog) {
            String norm = it.norm;
            if (norm == null || it.type < Item.LIVE || it.type > Item.SERIES) continue;
            boolean match = true;
            for (String w : words) {
                if (!norm.contains(w)) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            int rank = norm.startsWith(query) ? 0 : norm.contains(wordStart) ? 1 : 2;
            hits[it.type][rank].add(it);
        }
        String[] titles = {"Chaînes", "Films", "Séries"};
        int[] order = {Item.LIVE, Item.VOD, Item.SERIES};
        List<Row> rows = new ArrayList<>();
        for (int kind : order) {
            List<Item> ranked = new ArrayList<>(hits[kind][0]);
            ranked.addAll(hits[kind][1]);
            ranked.addAll(hits[kind][2]);
            if (ranked.isEmpty()) continue;
            List<Item> shown = kind == Item.LIVE
                    ? new ArrayList<>(ranked.subList(0, Math.min(max, ranked.size())))
                    : Titles.unique(ranked, max);
            rows.add(Row.ready(titles[kind], kind, shown));
        }
        return rows;
    }

    // ---- shelves -------------------------------------------------------

    @Override
    public void load(Row row) {
        // Search results are always complete.
    }

    @Override
    public void onCardFocus(Row row, Item item, int position, RecyclerView list) {
        if (list != null) Ui.snapToStart(list, position);
        Ui.snapToStart(rowsView, adapter.indexOf(row));
    }

    @Override
    public void onCardClick(Row row, Item item, int position) {
        if (item != null) Nav.open(this, row, item, position);
    }

    @Override
    public boolean onCardLongClick(Row row, Item item) {
        boolean added = App.store().toggleFavorite(item);
        Ui.toast(this, added ? "Ajouté à Ma liste" : "Retiré de Ma liste");
        return true;
    }
}
