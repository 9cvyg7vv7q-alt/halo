package app.halotv;

import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** The vertical list of shelves. */
final class RowsAdapter extends RecyclerView.Adapter<RowsAdapter.Holder> {

    interface Loader {
        /** Asked the first time a shelf that has no items yet comes on screen. */
        void load(Row row);
    }

    private final List<Row> rows = new ArrayList<>();
    private final CardsAdapter.Listener listener;
    private final Loader loader;
    private final RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
    private RecyclerView host;

    RowsAdapter(CardsAdapter.Listener listener, Loader loader) {
        this.listener = listener;
        this.loader = loader;
        pool.setMaxRecycledViews(0, 40);
    }

    void setRows(List<Row> list) {
        rows.clear();
        rows.addAll(list);
        notifyDataSetChanged();
    }

    int indexOf(Row row) {
        return rows.indexOf(row);
    }

    /** Refreshes one shelf in place, without disturbing the others. */
    void rowChanged(Row row) {
        int i = rows.indexOf(row);
        if (i < 0 || host == null) return;
        RecyclerView.ViewHolder vh = host.findViewHolderForAdapterPosition(i);
        if (vh instanceof Holder) ((Holder) vh).show(row);
    }

    @Override
    public void onAttachedToRecyclerView(RecyclerView recyclerView) {
        host = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView recyclerView) {
        host = null;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.row, parent, false);
        Holder h = new Holder(v, new CardsAdapter(listener));
        h.list.setRecycledViewPool(pool);
        return h;
    }

    @Override
    public void onBindViewHolder(Holder h, int position) {
        Row row = rows.get(position);
        h.row = row;
        h.show(row);
        if (row.scroll != null) h.lm.onRestoreInstanceState(row.scroll);
        else h.lm.scrollToPosition(0);
        if (row.state == Row.IDLE && row.items == null) loader.load(row);
    }

    @Override
    public void onViewRecycled(Holder h) {
        if (h.row != null) h.row.scroll = h.lm.onSaveInstanceState();
        h.row = null;
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final RecyclerView list;
        final LinearLayoutManager lm;
        final CardsAdapter cards;
        Row row;

        Holder(View v, CardsAdapter cards) {
            super(v);
            this.cards = cards;
            title = v.findViewById(R.id.row_title);
            list = v.findViewById(R.id.row_list);
            lm = new LinearLayoutManager(v.getContext(), RecyclerView.HORIZONTAL, false);
            list.setLayoutManager(lm);
            list.setItemAnimator(null);
            list.setAdapter(cards);
        }

        void show(Row r) {
            boolean filled = r.items != null && !r.items.isEmpty();
            if (filled) {
                // The number of titles, quieter than the name of the shelf.
                SpannableString text = new SpannableString(r.title + "   " + r.items.size());
                int from = r.title.length();
                text.setSpan(new ForegroundColorSpan(0xFF7D8290), from, text.length(), 0);
                text.setSpan(new RelativeSizeSpan(0.85f), from, text.length(), 0);
                title.setText(text);
            } else {
                title.setText(r.title);
            }
            boolean wide = filled ? r.items.get(0).type == Item.LIVE : r.type == Item.LIVE;
            int height = Ui.dp(list.getContext(), wide ? 146 : 180);
            ViewGroup.LayoutParams lp = list.getLayoutParams();
            if (lp.height != height) {
                lp.height = height;
                list.setLayoutParams(lp);
            }
            cards.setRow(r);
        }
    }
}
