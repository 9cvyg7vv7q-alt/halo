package app.halotv;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.util.List;
import java.util.Locale;

/**
 * Full-screen player.
 * Live TV: up/down change channel, OK shows the channel and the current programme.
 * Films and episodes: left/right skip, OK shows the controls (pause, audio, subtitles).
 */
public class PlayerActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOverlay = new Runnable() {
        @Override
        public void run() {
            overlay.setVisibility(View.GONE);
        }
    };
    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            if (player != null) playCurrent(false);
        }
    };

    private PlayerView view;
    private TextView overlay;
    private ExoPlayer player;

    private List<Item> list;
    private int index;
    private Item item;
    private boolean resume;
    private String liveFormat;
    private boolean triedOtherFormat;
    private boolean failed;
    private int retries;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        list = App.playlist;
        index = App.playlistIndex;
        if (list == null || index < 0 || index >= list.size()) {
            list = null;
            finish();
            return;
        }
        setContentView(R.layout.activity_player);
        view = findViewById(R.id.player);
        overlay = findViewById(R.id.overlay);
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        view.setShowSubtitleButton(true);
        view.setControllerShowTimeoutMs(4000);
        view.setKeepScreenOn(true);
        resume = getIntent().getBooleanExtra("resume", false);
        liveFormat = App.store().liveFormat();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (list == null) return;

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(XtreamApi.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);
        player = new ExoPlayer.Builder(this)
                .setRenderersFactory(new DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .setSeekBackIncrementMs(10000)
                .setSeekForwardIncrementMs(30000)
                .build();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage(Locale.getDefault().getLanguage())
                .build());
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    retries = 0;
                    // The other stream format worked where the saved one did not: keep it.
                    if (item != null && item.type == Item.LIVE && triedOtherFormat) {
                        App.store().setLiveFormat(liveFormat);
                    }
                } else if (state == Player.STATE_ENDED) {
                    onEnded();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                onError(error);
            }
        });
        view.setPlayer(player);
        playCurrent(resume);
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            saveProgress();
            view.setPlayer(null);
            player.release();
            player = null;
        }
        // Coming back to the app later continues where it stopped.
        resume = true;
    }

    // ---- playback ------------------------------------------------------

    private void playCurrent(boolean fromSavedPosition) {
        item = list.get(index);
        failed = false;
        boolean live = item.type == Item.LIVE;

        MediaItem.Builder media = new MediaItem.Builder().setUri(App.api().streamUrl(item, liveFormat));
        if (live && "m3u8".equals(liveFormat)) media.setMimeType(MimeTypes.APPLICATION_M3U8);
        long start = !live && fromSavedPosition ? App.store().resumePos(item) : 0;

        view.setUseController(!live);
        // No explicit position for live TV, so that playback starts at the live edge.
        if (start > 0) player.setMediaItem(media.build(), start);
        else player.setMediaItem(media.build());
        player.prepare();
        player.setPlayWhenReady(true);
        announce();
    }

    /** Shows what is playing for a few seconds; for live TV, adds the current programme. */
    private void announce() {
        final Item it = item;
        StringBuilder sb = new StringBuilder(it.title());
        if (it.type == Item.EPISODE && !it.name.isEmpty()) sb.append('\n').append(it.name);
        if (it.type == Item.LIVE && list.size() > 1) {
            sb.append("   ").append(index + 1).append(" / ").append(list.size());
        }
        final String head = sb.toString();
        show(head, 4000);
        if (it.type != Item.LIVE) return;
        App.async(new App.Job<String[]>() {
            @Override
            public String[] run() throws Exception {
                return App.api().nowNext(it.id);
            }
        }, new App.Done<String[]>() {
            @Override
            public void done(String[] guide, Exception error) {
                if (player == null || item != it || failed || guide == null || guide[0].isEmpty()) return;
                if (overlay.getVisibility() == View.VISIBLE) overlay.setText(head + "\n" + guide[0]);
            }
        });
    }

    private void onEnded() {
        if (item.type == Item.LIVE) {
            retryLater();
            return;
        }
        App.store().clearResume(item);
        if (item.type == Item.EPISODE && index + 1 < list.size()) {
            index++;
            playCurrent(false);
        } else {
            finish();
        }
    }

    private void onError(PlaybackException error) {
        if (item.type == Item.LIVE) {
            if (!triedOtherFormat) {
                triedOtherFormat = true;
                liveFormat = "ts".equals(liveFormat) ? "m3u8" : "ts";
                playCurrent(false);
                return;
            }
            if (retries < 3) {
                retryLater();
                return;
            }
        }
        saveProgress();
        failed = true;
        show("Lecture impossible (" + error.getErrorCodeName() + ")\nOK : réessayer   •   Retour : quitter", 0);
    }

    private void retryLater() {
        retries++;
        show("Reconnexion…", 0);
        handler.removeCallbacks(retry);
        handler.postDelayed(retry, 2000);
    }

    private void zap(int step) {
        int n = list.size();
        if (n < 2) return;
        index = ((index + step) % n + n) % n;
        triedOtherFormat = false;
        retries = 0;
        handler.removeCallbacks(retry);
        playCurrent(false);
    }

    private void saveProgress() {
        if (item == null || item.type == Item.LIVE) return;
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (dur <= 0) return;
        if (pos > dur * 0.95) App.store().clearResume(item);
        else if (pos > 15000) App.store().saveResume(item, pos, dur);
    }

    private void show(String text, long hideAfterMs) {
        overlay.setText(text);
        overlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOverlay);
        if (hideAfterMs > 0) handler.postDelayed(hideOverlay, hideAfterMs);
    }

    // ---- remote control ------------------------------------------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (player == null || item == null) return super.dispatchKeyEvent(event);
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;

        if (failed && ok) {
            if (first) {
                triedOtherFormat = false;
                retries = 0;
                playCurrent(true);
            }
            return true;
        }

        if (item.type == Item.LIVE) {
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_CHANNEL_UP
                    || key == KeyEvent.KEYCODE_PAGE_UP) {
                if (first) zap(1);
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_CHANNEL_DOWN
                    || key == KeyEvent.KEYCODE_PAGE_DOWN) {
                if (first) zap(-1);
                return true;
            }
            if (ok) {
                if (first) announce();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        if (!view.isControllerFullyVisible()) {
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down) {
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT) player.seekForward();
                    else player.seekBack();
                    long dur = player.getDuration();
                    show(Ui.time(player.getCurrentPosition()) + (dur > 0 ? " / " + Ui.time(dur) : ""), 1500);
                }
                return true;
            }
        } else if (key == KeyEvent.KEYCODE_BACK) {
            if (!down) view.hideController();
            return true;
        }
        return view.dispatchKeyEvent(event) || super.dispatchKeyEvent(event);
    }
}
