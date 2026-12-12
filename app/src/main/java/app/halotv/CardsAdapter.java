package app.halotv;

import android.content.Context;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

/** The cards of one shelf. Shows a single message card while loading, on error or when empty. */
final class CardsAdapter extends RecyclerView.Adapter<CardsAdapter.Holder> {

    interface Listener {
        /** item is null for the message card. */
        void onCardFocus(Row row, Item item, int position, RecyclerView list);

        void onCardClick(Row row, Item item, int position);

        boolean onCardLongClick(Row row, Item item);
    }

    private final Listener listener;
    private Row row;
    private RecyclerView list;

    CardsAdapter(Listener listener) {
        this.listener = listener;
    }

    void setRow(Row row) {
        this.row = row;
        notifyDataSetChanged();
    }

    private boolean messageOnly() {
        return row == null || row.items == null || row.items.isEmpty();
    }

    private Item itemAt(int position) {
        if (messageOnly() || position < 0 || position >= row.items.size()) return null;
        return row.items.get(position);
    }

    @Override
    public void onAttachedToRecyclerView(RecyclerView recyclerView) {
        list = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView recyclerView) {
        list = null;
    }

    @Override
    public int getItemCount() {
        if (row == null) return 0;
        return messageOnly() ? 1 : row.items.size();
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.card, parent, false);
        Holder h = new Holder(v);
        h.owner = this;
        return h;
    }

    @Override
    public void onBindViewHolder(Holder h, int position) {
        h.owner = this;
        Context c = h.itemView.getContext();
        Item it = itemAt(position);
        boolean wide = it != null ? it.type == Item.LIVE : row.type == Item.LIVE;

        int w = Ui.dp(c, wide ? 168 : 104);
        int ht = Ui.dp(c, wide ? 94 : 156);
        ViewGroup.LayoutParams tileLp = h.tile.getLayoutParams();
        if (tileLp.width != w || tileLp.height != ht) {
            tileLp.width = w;
            tileLp.height = ht;
            h.tile.setLayoutParams(tileLp);
        }
        ViewGroup.LayoutParams labelLp = h.label.getLayoutParams();
        if (labelLp.width != w) {
            labelLp.width = w;
            h.label.setLayoutParams(labelLp);
        }
        if (!h.itemView.isFocused()) {
            h.itemView.animate().cancel();
            h.itemView.setScaleX(1f);
            h.itemView.setScaleY(1f);
            h.itemView.setTranslationZ(0f);
        }

        if (it == null) {
            Img.load(h.image, null);
            h.fallback.setVisibility(View.VISIBLE);
            h.fallback.setText(row.state == Row.ERROR ? "Erreur de chargement\nOK pour réessayer"
                    : row.state == Row.READY ? "Aucun contenu" : "Chargement…");
            h.label.setText("");
            h.label.setVisibility(wide ? View.INVISIBLE : View.GONE);
            h.resume.setVisibility(View.GONE);
            h.badge.setVisibility(View.GONE);
            return;
        }

        boolean hasIcon = it.icon != null && !it.icon.isEmpty();
        int pad = wide ? Ui.dp(c, 14) : 0;
        h.image.setPadding(pad, pad, pad, pad);
        h.image.setScaleType(wide ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        Img.load(h.image, it.icon);

        // Posters hide this text once loaded; channel logos are see-through, so hide it up front.
        h.fallback.setText(it.title());
        h.fallback.setVisibility(wide && hasIcon ? View.GONE : View.VISIBLE);

        if (wide) {
            h.label.setVisibility(View.VISIBLE);
            h.label.setText(it.name);
        } else {
            h.label.setVisibility(View.GONE);
        }

        String marks = wide ? "" : Titles.of(it).badge;
        h.badge.setText(marks);
        h.badge.setVisibility(marks.isEmpty() ? View.GONE : View.VISIBLE);

        if (it.duration > 0 && it.resumePos > 0) {
            h.resume.setVisibility(View.VISIBLE);
            h.resume.setProgress((int) (it.resumePos * 1000 / it.duration));
        } else {
            h.resume.setVisibility(View.GONE);
        }
    }

    /** Gives the focus to the card at this position, scrolling it into view when needed. */
    void focusAt(final int position) {
        final RecyclerView rv = list;
        if (rv == null) return;
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(position);
        if (vh != null) {
            vh.itemView.requestFocus();
            return;
        }
        rv.scrollToPosition(position);
        rv.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder later = rv.findViewHolderForAdapterPosition(position);
                if (later != null) later.itemView.requestFocus();
            }
        });
    }

    /**
     * Cards move from one shelf to another through the shared pool of views, so a card must
     * never keep the shelf that created it: "owner" is set again at each binding.
     */
    static final class Holder extends RecyclerView.ViewHolder {
        final View tile;
        final ImageView image;
        final TextView fallback;
        final TextView label;
        final TextView badge;
        final ProgressBar resume;
        CardsAdapter owner;

        Holder(View v) {
            super(v);
            tile = v.findViewById(R.id.tile);
            image = v.findViewById(R.id.image);
            fallback = v.findViewById(R.id.fallback);
            label = v.findViewById(R.id.label);
            badge = v.findViewById(R.id.badge);
            resume = v.findViewById(R.id.resume);
            tile.setClipToOutline(true);

            v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View view, boolean hasFocus) {
                    Ui.focusScale(view, hasFocus);
                    CardsAdapter a = owner;
                    if (!hasFocus || a == null || a.row == null) return;
                    int p = getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) a.listener.onCardFocus(a.row, a.itemAt(p), p, a.list);
                }
            });
            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    CardsAdapter a = owner;
                    int p = getBindingAdapterPosition();
                    if (a != null && a.row != null && p != RecyclerView.NO_POSITION) {
                        a.listener.onCardClick(a.row, a.itemAt(p), p);
                    }
                }
            });
            v.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View view) {
                    CardsAdapter a = owner;
                    if (a == null) return false;
                    Item it = a.itemAt(getBindingAdapterPosition());
                    return it != null && a.listener.onCardLongClick(a.row, it);
                }
            });
            // Left and right stay inside the shelf: one card at a time, and nothing past either end,
            // even when the key is held down and the next card is not on screen yet.
            v.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View view, int keyCode, KeyEvent event) {
                    if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
                    CardsAdapter a = owner;
                    int p = getBindingAdapterPosition();
                    if (a == null || p == RecyclerView.NO_POSITION) return true;
                    int target = p + (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    if (target >= 0 && target < a.getItemCount()) a.focusAt(target);
                    return true;
                }
            });
        }
    }
}
