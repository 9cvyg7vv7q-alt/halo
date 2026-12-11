package app.halotv;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Search across channels, films and series. The whole catalogue is downloaded on first use. */
public class SearchActivity extends Activity implements CardsAdapter.Listener, RowsAdapter.Loader {
    private static final int MAX_PER_KIND = 150;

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
                App.main().postDelayed(task, 700);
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
        status.setText("Tape au moins 2 lettres.");
        input.requestFocus();
    }

    @Override
    protected void onDestroy() {
        App.main().removeCallbacks(task);
        super.onDestroy();
    }

    private void search() {
        if (isDestroyed()) return;
        String query = normalize(input.getText().toString());
        if (query.length() < 2) {
            adapter.setRows(new ArrayList<Row>());
            status.setText("Tape au moins 2 lettres.");
            return;
        }
        if (catalog != null) {
            filter(query);
            return;
        }
        if (loading) return;
        loading = true;
        status.setText("Chargement du catalogue complet (une seule fois, cela peut prendre un moment)…");
        App.async(new App.Job<List<Item>>() {
            @Override
            public List<Item> run() throws Exception {
                return loadCatalog();
            }
        }, new App.Done<List<Item>>() {
            @Override
            public void done(List<Item> all, Exception error) {
                loading = false;
                if (isDestroyed()) return;
                if (error != null) {
                    status.setText("Chargement impossible : " + Ui.msg(error) + ".");
                    return;
                }
                catalog = all;
                search();
            }
        });
    }

    /** Channels, films and series in one list, without the 4K titles when they are hidden. */
    private static List<Item> loadCatalog() throws Exception {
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
        for (Item it : all) {
            if (it.norm == null) it.norm = normalize(it.name);
        }
        return all;
    }

    private void filter(String query) {
        String[] words = query.split("\\s+");
        List<Item> live = new ArrayList<>();
        List<Item> films = new ArrayList<>();
        List<Item> series = new ArrayList<>();
        for (Item it : catalog) {
            if (it.norm == null) continue;
            boolean match = true;
            for (String w : words) {
                if (!it.norm.contains(w)) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            List<Item> target = it.type == Item.LIVE ? live : it.type == Item.VOD ? films : series;
            if (target.size() < MAX_PER_KIND) target.add(it);
        }
        List<Row> rows = new ArrayList<>();
        if (!live.isEmpty()) rows.add(Row.ready("Chaînes", Item.LIVE, live));
        if (!films.isEmpty()) rows.add(Row.ready("Films", Item.VOD, films));
        if (!series.isEmpty()) rows.add(Row.ready("Séries", Item.SERIES, series));
        adapter.setRows(rows);
        status.setText(rows.isEmpty() ? "Aucun résultat." : "");
    }

    /** Lower case without accents, so that "téléfoot" matches "TELEFOOT". */
    private static String normalize(String s) {
        String plain = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return plain.toLowerCase(Locale.ROOT).trim();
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
