package app.halotv;

import android.content.Context;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;

final class Img {
    private Img() {}

    /** Loads the picture, or empties the view when there is no usable address. */
    static void load(ImageView view, String url) {
        if (!usable(url)) {
            clear(view);
            return;
        }
        Glide.with(view.getContext().getApplicationContext()).load(url.trim()).into(view);
    }

    /** Same, with a short fade-in: for the large background pictures, not for the cards. */
    static void fade(ImageView view, String url) {
        if (!usable(url)) {
            clear(view);
            return;
        }
        Glide.with(view.getContext().getApplicationContext()).load(url.trim())
                .transition(DrawableTransitionOptions.withCrossFade(220)).into(view);
    }

    private static boolean usable(String url) {
        return url != null && url.trim().toLowerCase().startsWith("http");
    }

    private static void clear(ImageView view) {
        Context app = view.getContext().getApplicationContext();
        Glide.with(app).clear(view);
        view.setImageDrawable(null);
    }
}
