package app.halotv;

import android.content.Context;
import android.widget.ImageView;

import com.bumptech.glide.Glide;

final class Img {
    private Img() {}

    /** Loads the picture, or empties the view when there is no usable address. */
    static void load(ImageView view, String url) {
        Context app = view.getContext().getApplicationContext();
        if (url == null || !url.trim().toLowerCase().startsWith("http")) {
            Glide.with(app).clear(view);
            view.setImageDrawable(null);
            return;
        }
        Glide.with(app).load(url.trim()).into(view);
    }
}
