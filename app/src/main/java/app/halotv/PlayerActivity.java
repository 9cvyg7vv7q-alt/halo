package app.halotv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Full-screen player.
 * Live TV: up/down change channel, OK shows the channel and the current programme.
 * Films and episodes: any key brings the controls back; OK pauses, left/right move in the
 * film, and the buttons give the next episode, the audio track, the subtitles, the picture
 * size and the sound/picture synchronisation. At the end of an episode a card announces the
 * next one, which then starts by itself.
 */
public class PlayerActivity extends Activity {
    private static final long HIDE_AFTER_MS = 5000;
    /** The next episode is announced this long before the end. */
    private static final long NEXT_CARD_MS = 25000;
    private static final int SYNC_STEP_MS = 25;
    private static final int SYNC_MAX_MS = 1500;

    /**
     * Moves the sound earlier or later. The picture follows the clock given by the sound
     * output; shifting what that clock says shifts the picture against the sound, which is
     * heard as the sound moving the other way.
     */
    private static final class SyncSink extends ForwardingAudioSink {
        volatile long delayUs;

        SyncSink(AudioSink sink) {
            super(sink);
        }

        @Override
        public long getCurrentPositionUs(boolean sourceEnded) {
            long position = super.getCurrentPositionUs(sourceEnded);
            return position == CURRENT_POSITION_NOT_SET ? position : position + delayUs;
        }
    }

    private static final int[] RESIZE_MODES = {AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL};
    private static final String[] RESIZE_NAMES = {"Image : ajustée", "Image : zoom", "Image : étirée"};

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
    private final Runnable hideControls = new Runnable() {
        @Override
        public void run() {
            hideControlsNow();
        }
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };
    private final Runnable applySeek = new Runnable() {
        @Override
        public void run() {
            if (player != null && pendingSeek >= 0) player.seekTo(pendingSeek);
            pendingSeek = -1;
        }
    };
    private final Runnable watchEnd = new Runnable() {
        @Override
        public void run() {
            updateNextCard();
            handler.postDelayed(this, 1000);
        }
    };

    private PlayerView view;
    private TextView overlay;
    private View controls;
    private TextView ctlTitle;
    private TextView ctlSub;
    private TextView ctlPos;
    private TextView ctlDur;
    private SeekBar seek;
    private TextView btnPlay;
    private TextView btnPrev;
    private TextView btnNext;
    private TextView btnResize;
    private TextView btnSync;
    private TextView nextCard;
    private ExoPlayer player;
    private SyncSink sink;

    private List<Item> list;
    private int index;
    private Item item;
    private boolean resume;
    private String liveFormat;
    private boolean triedOtherFormat;
    private boolean failed;
    private boolean liveRecorded;
    private boolean dialogOpen;
    private boolean siblingsAsked;
    private int retries;
    private int resizeIndex;
    /** Where the user is heading while holding left/right; -1 when not seeking. */
    private long pendingSeek = -1;
    /** True while left/right set the sound/picture synchronisation. */
    private boolean syncMode;
    /** True when the sound is decoded by the bundled FFmpeg decoder rather than by the device. */
    private boolean softwareSound;
    /** The user sent the "next episode" card away for this episode. */
    private boolean nextDismissed;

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
        controls = findViewById(R.id.controls);
        ctlTitle = findViewById(R.id.ctl_title);
        ctlSub = findViewById(R.id.ctl_sub);
        ctlPos = findViewById(R.id.ctl_pos);
        ctlDur = findViewById(R.id.ctl_dur);
        seek = findViewById(R.id.ctl_seek);
        btnPlay = findViewById(R.id.btn_play);
        btnPrev = findViewById(R.id.btn_prev);
        btnNext = findViewById(R.id.btn_next);
        btnResize = findViewById(R.id.btn_resize);
        btnSync = findViewById(R.id.btn_sync);
        nextCard = findViewById(R.id.next_card);

        // The app draws its own controls: the stock ones are switched off.
        view.setUseController(false);
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        view.setKeepScreenOn(true);

        // With a mouse-style remote or a touch screen: a click on the picture shows or hides the controls.
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (player == null || item == null || failed) return;
                if (item.type == Item.LIVE) announce();
                else if (syncMode) leaveSync();
                else if (controls.getVisibility() == View.VISIBLE) hideControlsNow();
                else showControls(btnPlay);
            }
        });
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlay();
            }
        });
        btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                jump(-1);
            }
        });
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                jump(1);
            }
        });
        findViewById(R.id.btn_audio).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseTrack(C.TRACK_TYPE_AUDIO);
            }
        });
        findViewById(R.id.btn_subs).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseTrack(C.TRACK_TYPE_TEXT);
            }
        });
        btnResize.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resizeIndex = (resizeIndex + 1) % RESIZE_MODES.length;
                view.setResizeMode(RESIZE_MODES[resizeIndex]);
                show(RESIZE_NAMES[resizeIndex], 1800);
            }
        });
        btnSync.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enterSync();
            }
        });
        nextCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                jump(1);
            }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) scrubTo(progress * 1000L);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        seek.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                v.setScaleY(hasFocus ? 1.6f : 1f);
            }
        });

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

        // Sound formats the device cannot decode itself (Dolby, DTS…) go through the bundled
        // FFmpeg decoder; the setting forces it for every format.
        int audioMode = App.store().softwareAudio()
                ? DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                : DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON;

        // Try to play even when the file is above what the device announces (4K on a Full HD stick).
        DefaultTrackSelector selector = new DefaultTrackSelector(this);
        selector.setParameters(selector.buildUponParameters()
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setPreferredAudioLanguage(Locale.getDefault().getLanguage()));

        // The sound output is wrapped so that its timing against the picture can be adjusted.
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override
            protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput,
                    boolean enableAudioTrackPlaybackParams) {
                AudioSink output = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams);
                if (output == null) return null;
                sink = new SyncSink(output);
                return sink;
            }
        };
        renderers.setExtensionRendererMode(audioMode).setEnableDecoderFallback(true);
        sink = null;
        softwareSound = false;

        player = new ExoPlayer.Builder(this)
                .setRenderersFactory(renderers)
                .setTrackSelector(selector)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    onReady();
                } else if (state == Player.STATE_ENDED) {
                    onEnded();
                }
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                updatePlayButton();
                scheduleHide();
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                checkTracks(tracks);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                onError(error);
            }
        });
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override
            public void onAudioDecoderInitialized(EventTime eventTime, String decoderName,
                    long initializedTimestampMs, long initializationDurationMs) {
                // The two ways of decoding do not have the same delay: each keeps its own setting.
                softwareSound = decoderName != null && decoderName.startsWith("ffmpeg");
                applyDelay();
                if (syncMode) showSync();
            }
        });
        applyDelay();
        view.setPlayer(player);
        view.setResizeMode(RESIZE_MODES[resizeIndex]);
        playCurrent(resume);
        loadSiblings();
    }

    /**
     * An episode started alone (from "continue watching") does not know its neighbours:
     * fetch the series so that "next episode" and automatic chaining work there too.
     */
    private void loadSiblings() {
        if (siblingsAsked || item.type != Item.EPISODE || list.size() > 1 || item.seriesId.isEmpty()) return;
        siblingsAsked = true;
        final Item playing = item;
        final Item series = new Item();
        series.type = Item.SERIES;
        series.id = playing.seriesId;
        series.name = playing.seriesName;
        series.icon = playing.icon;
        App.async(new App.Job<XtreamApi.Info>() {
            @Override
            public XtreamApi.Info run() throws Exception {
                return App.api().seriesInfo(series);
            }
        }, new App.Done<XtreamApi.Info>() {
            @Override
            public void done(XtreamApi.Info info, Exception error) {
                if (player == null || info == null || item != playing) return;
                List<Item> all = new ArrayList<>();
                for (XtreamApi.Season season : info.seasons) all.addAll(season.episodes);
                for (int i = 0; i < all.size(); i++) {
                    if (!all.get(i).id.equals(playing.id)) continue;
                    all.set(i, playing);
                    list = all;
                    index = i;
                    btnPrev.setVisibility(i > 0 ? View.VISIBLE : View.GONE);
                    btnNext.setVisibility(i + 1 < all.size() ? View.VISIBLE : View.GONE);
                    return;
                }
            }
        });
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
            sink = null;
        }
        syncMode = false;
        if (controls != null) controls.setVisibility(View.GONE);
        if (nextCard != null) nextCard.setVisibility(View.GONE);
        if (overlay != null) overlay.setVisibility(View.GONE);
        // Coming back to the app later continues where it stopped.
        resume = true;
    }

    // ---- playback ------------------------------------------------------

    private void playCurrent(boolean fromSavedPosition) {
        item = list.get(index);
        failed = false;
        liveRecorded = false;
        pendingSeek = -1;
        syncMode = false;
        nextDismissed = false;
        nextCard.setVisibility(View.GONE);
        handler.removeCallbacks(applySeek);
        handler.removeCallbacks(watchEnd);
        boolean live = item.type == Item.LIVE;
        if (item.type == Item.EPISODE) handler.postDelayed(watchEnd, 1000);

        MediaItem.Builder media = new MediaItem.Builder().setUri(App.api().streamUrl(item, liveFormat));
        if (live && "m3u8".equals(liveFormat)) media.setMimeType(MimeTypes.APPLICATION_M3U8);
        long start = !live && fromSavedPosition ? App.store().resumePos(item) : 0;

        // No explicit position for live TV, so that playback starts at the live edge.
        if (start > 0) player.setMediaItem(media.build(), start);
        else player.setMediaItem(media.build());
        player.prepare();
        player.setPlayWhenReady(true);

        if (live) {
            hideControlsNow();
            announce();
        } else {
            overlay.setVisibility(View.GONE);
            describe();
            showControls(btnPlay);
        }
    }

    private void onReady() {
        retries = 0;
        if (item == null || item.type != Item.LIVE) return;
        // The other stream format worked where the saved one did not: keep it.
        if (triedOtherFormat) App.store().setLiveFormat(liveFormat);
        if (!liveRecorded) {
            liveRecorded = true;
            App.store().addRecentChannel(item);
        }
    }

    private void onEnded() {
        if (item.type == Item.LIVE) {
            retryLater();
            return;
        }
        Store store = App.store();
        store.markSeen(item);
        if (item.type == Item.EPISODE && index + 1 < list.size()) {
            index++;
            store.saveResume(list.get(index), 0, 0);
            playCurrent(false);
        } else {
            store.clearResume(item);
            finish();
        }
    }

    private void onError(PlaybackException error) {
        if (item.type != Item.LIVE && player != null) {
            // Many servers close the connection a little before the true end of the file.
            long dur = player.getDuration();
            if (dur > 0 && player.getCurrentPosition() > dur - 20000) {
                onEnded();
                return;
            }
        }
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
        syncMode = false;
        nextCard.setVisibility(View.GONE);
        hideControlsNow();
        show("Lecture impossible : " + reason(error) + ".\nOK : réessayer   •   Retour : quitter", 0);
    }

    private static String reason(PlaybackException error) {
        switch (error.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return "ce format n'est pas pris en charge par l'appareil (souvent le cas de la 4K)";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return "serveur injoignable";
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
                return "le serveur a refusé ce contenu (fichier absent ou trop de connexions en même temps)";
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
                return "fichier illisible";
            default:
                return error.getErrorCodeName();
        }
    }

    /** Says so when the picture or the sound of the file cannot be played, instead of staying silent. */
    private void checkTracks(Tracks tracks) {
        if (item == null || failed) return;
        if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
            show("Image non prise en charge par cet appareil (souvent le cas de la 4K).\n"
                    + "Essaie « Lecteur externe » depuis la fiche du film.", 9000);
        } else if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
            show("Son non pris en charge pour ce fichier.\nEssaie une autre piste avec le bouton Audio.", 9000);
        }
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

    /** Previous or next episode. */
    private void jump(int step) {
        int target = index + step;
        if (item.type != Item.EPISODE || target < 0 || target >= list.size()) return;
        saveProgress();
        index = target;
        playCurrent(false);
    }

    /** Shortly before the end of an episode, announces the next one; it then starts by itself. */
    private void updateNextCard() {
        boolean show = false;
        if (player != null && item != null && item.type == Item.EPISODE && !failed && !syncMode
                && !nextDismissed && index + 1 < list.size()) {
            long dur = player.getDuration();
            long left = dur - player.getCurrentPosition();
            if (dur > 2 * NEXT_CARD_MS && left <= NEXT_CARD_MS) {
                Item next = list.get(index + 1);
                StringBuilder sb = new StringBuilder("Épisode suivant");
                if (player.isPlaying()) sb.append(" dans ").append(Math.max(1, (left + 999) / 1000)).append(" s");
                sb.append("\nS").append(next.season).append(" E").append(next.episode);
                if (!next.name.isEmpty()) sb.append("   •   ").append(next.name);
                sb.append("\nOK : lancer maintenant   •   Retour : masquer");
                nextCard.setText(sb.toString());
                show = true;
            }
        }
        nextCard.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // ---- sound / picture synchronisation -------------------------------

    private void applyDelay() {
        if (sink != null) sink.delayUs = App.store().audioDelayMs(softwareSound) * 1000L;
    }

    private void enterSync() {
        if (player == null || failed) return;
        syncMode = true;
        hideControlsNow();
        nextCard.setVisibility(View.GONE);
        showSync();
    }

    private void leaveSync() {
        syncMode = false;
        overlay.setVisibility(View.GONE);
        showControls(btnSync);
    }

    private void showSync() {
        int delay = App.store().audioDelayMs(softwareSound);
        String state = delay == 0 ? "aucun décalage"
                : delay > 0 ? "son retardé de " + delay + " ms" : "son avancé de " + (-delay) + " ms";
        show("Synchro du son : " + state
                + "\n◀  le son arrive trop tard   •   ▶  le son arrive trop tôt"
                + "\nOK : terminé", 0);
    }

    private void nudgeSync(int direction) {
        boolean software = softwareSound;
        int delay = App.store().audioDelayMs(software) + direction * SYNC_STEP_MS;
        delay = Math.max(-SYNC_MAX_MS, Math.min(SYNC_MAX_MS, delay));
        App.store().setAudioDelayMs(software, delay);
        applyDelay();
        showSync();
    }

    /**
     * Remembers the position. Near the end, the film counts as watched and, for a series,
     * the next episode takes its place in "continue watching".
     */
    private void saveProgress() {
        if (item == null || item.type == Item.LIVE || player == null) return;
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (dur <= 0) return;
        Store store = App.store();
        if (pos > dur * 0.95) {
            store.markSeen(item);
            if (item.type == Item.EPISODE && index + 1 < list.size()) store.saveResume(list.get(index + 1), 0, 0);
            else store.clearResume(item);
        } else if (pos > 15000) {
            store.saveResume(item, pos, dur);
        }
    }

    // ---- messages ------------------------------------------------------

    private void show(String text, long hideAfterMs) {
        overlay.setText(text);
        overlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOverlay);
        if (hideAfterMs > 0) handler.postDelayed(hideOverlay, hideAfterMs);
    }

    /** Live TV: shows the channel for a few seconds, then adds the current programme. */
    private void announce() {
        final Item it = item;
        StringBuilder sb = new StringBuilder(it.title());
        if (list.size() > 1) sb.append("   ").append(index + 1).append(" / ").append(list.size());
        final String head = sb.toString();
        show(head, 4000);
        App.async(new App.Job<String[]>() {
            @Override
            public String[] run() throws Exception {
                return App.api().nowNext(it.id);
            }
        }, new App.Done<String[]>() {
            @Override
            public void done(String[] guide, Exception error) {
                if (player == null || item != it || failed || guide == null || guide[0].isEmpty()) return;
                if (overlay.getVisibility() != View.VISIBLE) return;
                String text = head + "\n" + guide[0];
                if (!guide[1].isEmpty()) text += "\nEnsuite : " + guide[1];
                overlay.setText(text);
            }
        });
    }

    // ---- controls for films and episodes -------------------------------

    private void describe() {
        boolean episode = item.type == Item.EPISODE;
        ctlTitle.setText(episode && !item.seriesName.isEmpty() ? item.seriesName : item.name);
        String sub = "";
        if (episode) {
            sub = "Saison " + item.season + "   •   Épisode " + item.episode
                    + (item.name.isEmpty() ? "" : "   •   " + item.name);
        } else if (!item.year.isEmpty()) {
            sub = item.year;
        }
        ctlSub.setText(sub);
        btnPrev.setVisibility(episode && index > 0 ? View.VISIBLE : View.GONE);
        btnNext.setVisibility(episode && index + 1 < list.size() ? View.VISIBLE : View.GONE);
        seek.setProgress(0);
        seek.setSecondaryProgress(0);
        ctlPos.setText("");
        ctlDur.setText("");
    }

    private void showControls(View focus) {
        if (player == null || item == null || item.type == Item.LIVE || failed) return;
        boolean wasHidden = controls.getVisibility() != View.VISIBLE;
        if (wasHidden) {
            controls.setVisibility(View.VISIBLE);
            updatePlayButton();
            updateProgress();
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 500);
        }
        if (focus != null && (wasHidden || !controls.hasFocus())) focus.requestFocus();
        scheduleHide();
    }

    private void hideControlsNow() {
        handler.removeCallbacks(hideControls);
        handler.removeCallbacks(tick);
        if (controls != null) controls.setVisibility(View.GONE);
    }

    /** The controls leave after a few seconds, except while paused or while choosing a track. */
    private void scheduleHide() {
        handler.removeCallbacks(hideControls);
        if (player != null && player.getPlayWhenReady() && !dialogOpen) {
            handler.postDelayed(hideControls, HIDE_AFTER_MS);
        }
    }

    private void togglePlay() {
        if (player.getPlayWhenReady()) player.pause();
        else player.play();
        updatePlayButton();
        scheduleHide();
    }

    private void updatePlayButton() {
        if (player == null || btnPlay == null) return;
        btnPlay.setText(player.getPlayWhenReady() ? "⏸  Pause" : "▶  Lecture");
    }

    private void updateProgress() {
        if (player == null) return;
        long dur = player.getDuration();
        long pos = pendingSeek >= 0 ? pendingSeek : player.getCurrentPosition();
        if (dur > 0) {
            int max = (int) (dur / 1000);
            if (seek.getMax() != max) seek.setMax(max);
            seek.setProgress((int) (pos / 1000));
            seek.setSecondaryProgress((int) (player.getBufferedPosition() / 1000));
            ctlDur.setText(Ui.time(dur));
        } else {
            ctlDur.setText("");
        }
        ctlPos.setText(Ui.time(pos));
    }

    /** One step back or forward; the steps grow while the key stays down. */
    private void scrub(int direction, int repeat) {
        long dur = player.getDuration();
        if (dur <= 0) return;
        long step = repeat > 40 ? 60000 : repeat > 12 ? 30000 : 10000;
        long from = pendingSeek >= 0 ? pendingSeek : player.getCurrentPosition();
        scrubTo(Math.max(0, Math.min(dur - 2000, from + direction * step)));
    }

    /** Moves the bar at once, and the film itself once the user stops for a moment. */
    private void scrubTo(long position) {
        pendingSeek = Math.max(0, position);
        updateProgress();
        handler.removeCallbacks(applySeek);
        handler.postDelayed(applySeek, 350);
        scheduleHide();
    }

    // ---- audio tracks and subtitles ------------------------------------

    private void chooseTrack(final int type) {
        final List<Tracks.Group> groups = new ArrayList<>();
        final List<Integer> indexes = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        int checked = -1;
        if (type == C.TRACK_TYPE_TEXT) {
            labels.add("Désactivés");
            groups.add(null);
            indexes.add(-1);
            checked = 0;
        }
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                if (group.isTrackSelected(i)) checked = labels.size();
                labels.add(label(group.getTrackFormat(i), type, labels.size()));
                groups.add(group);
                indexes.add(i);
            }
        }
        if (labels.size() <= (type == C.TRACK_TYPE_TEXT ? 1 : 0)) {
            Ui.toast(this, type == C.TRACK_TYPE_TEXT ? "Aucun sous-titre dans ce fichier"
                    : "Aucune piste audio lisible dans ce fichier");
            return;
        }

        dialogOpen = true;
        handler.removeCallbacks(hideControls);
        new AlertDialog.Builder(this)
                .setTitle(type == C.TRACK_TYPE_TEXT ? "Sous-titres" : "Audio")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        applyTrack(type, groups.get(which), indexes.get(which));
                        dialog.dismiss();
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        dialogOpen = false;
                        scheduleHide();
                    }
                })
                .show();
    }

    private void applyTrack(int type, Tracks.Group group, int trackIndex) {
        if (player == null) return;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        if (group == null) {
            b.clearOverridesOfType(type).setTrackTypeDisabled(type, true);
        } else {
            b.setTrackTypeDisabled(type, false)
                    .setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), trackIndex));
        }
        player.setTrackSelectionParameters(b.build());
    }

    /** "Français   •   5.1   •   E-AC3" */
    private static String label(Format f, int type, int position) {
        List<String> parts = new ArrayList<>();
        String language = "";
        if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
            language = Locale.forLanguageTag(f.language).getDisplayLanguage(Locale.FRENCH);
        }
        if (!language.isEmpty()) {
            parts.add(language.substring(0, 1).toUpperCase(Locale.FRENCH) + language.substring(1));
        } else {
            parts.add("Piste " + (position + 1));
        }
        if (f.label != null && !f.label.isEmpty() && !f.label.equalsIgnoreCase(language)) parts.add(f.label);
        if (type == C.TRACK_TYPE_AUDIO) {
            if (f.channelCount == 1) parts.add("mono");
            else if (f.channelCount == 2) parts.add("stéréo");
            else if (f.channelCount == 6) parts.add("5.1");
            else if (f.channelCount == 8) parts.add("7.1");
            String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
            int slash = mime.indexOf('/');
            if (slash >= 0 && slash + 1 < mime.length()) {
                parts.add(mime.substring(slash + 1).replace("mp4a-latm", "aac").replace("vnd.", "")
                        .toUpperCase(Locale.ROOT));
            }
        }
        return android.text.TextUtils.join("   •   ", parts);
    }

    // ---- remote control ------------------------------------------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (player == null || item == null) return super.dispatchKeyEvent(event);
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER || key == KeyEvent.KEYCODE_BUTTON_A
                || key == KeyEvent.KEYCODE_BUTTON_SELECT;

        if (failed) {
            if (!ok) return super.dispatchKeyEvent(event);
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

        // Films and episodes.
        boolean back = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE;
        if (syncMode) {
            // Left and right move the sound, OK or Back ends the setting. Other keys
            // (volume…) keep their usual effect.
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) nudgeSync(key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                return true;
            }
            if (ok || back) {
                if (!down) leaveSync();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) return true;
            return super.dispatchKeyEvent(event);
        }
        boolean cardOnly = nextCard.getVisibility() == View.VISIBLE && controls.getVisibility() != View.VISIBLE;
        if (cardOnly && ok) {
            if (first) jump(1);
            return true;
        }
        if (cardOnly && back) {
            if (!down) {
                nextDismissed = true;
                nextCard.setVisibility(View.GONE);
            }
            return true;
        }

        // Keys of a full media remote first.
        switch (key) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_SPACE:
                if (first) {
                    togglePlay();
                    showControls(btnPlay);
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (down) {
                    showControls(seek);
                    scrub(key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ? 1 : -1, event.getRepeatCount());
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (first) jump(1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                if (first) jump(-1);
                return true;
            default:
                break;
        }

        boolean leftRight = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT;
        int direction = key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;

        if (controls.getVisibility() != View.VISIBLE) {
            // Nothing on screen: every navigation key brings the controls back.
            if (leftRight) {
                if (down) {
                    showControls(seek);
                    scrub(direction, event.getRepeatCount());
                }
                return true;
            }
            if (ok) {
                if (first) {
                    togglePlay();
                    showControls(btnPlay);
                }
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                    || key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_INFO) {
                if (first) showControls(btnPlay);
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        // Controls on screen: the focus moves between the bar and the buttons.
        if (down) scheduleHide();
        if (back) {
            if (!down) hideControlsNow();
            return true;
        }
        if (seek.isFocused()) {
            if (leftRight) {
                if (down) scrub(direction, event.getRepeatCount());
                return true;
            }
            if (ok) {
                if (first) togglePlay();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
