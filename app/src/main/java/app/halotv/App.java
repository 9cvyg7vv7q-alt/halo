package app.halotv;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {

    interface Job<T> {
        T run() throws Exception;
    }

    interface Done<T> {
        /** Called on the main thread; exactly one of the two arguments is null on failure. */
        void done(T value, Exception error);
    }

    private static App self;

    /** What the player should play; handed over in memory because lists can be long. */
    static List<Item> playlist;
    static int playlistIndex;
    /** Whole catalogue, loaded by the first search. */
    static List<Item> catalog;

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private XtreamApi api;

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        store = new Store(this);
    }

    static Store store() {
        return self.store;
    }

    static synchronized XtreamApi api() {
        if (self.api == null) {
            Store s = self.store;
            self.api = new XtreamApi(s.server(), s.user(), s.pass());
        }
        return self.api;
    }

    /** Call after the account changed. */
    static synchronized void reset() {
        self.api = null;
        catalog = null;
        playlist = null;
    }

    static Handler main() {
        return self.main;
    }

    /** Runs the job on a background thread, then hands the result to the main thread. */
    static <T> void async(final Job<T> job, final Done<T> done) {
        self.io.execute(new Runnable() {
            @Override
            public void run() {
                T value = null;
                Exception error = null;
                try {
                    value = job.run();
                } catch (Exception e) {
                    error = e;
                } catch (OutOfMemoryError e) {
                    error = new RuntimeException("mémoire insuffisante");
                }
                final T v = value;
                final Exception err = error;
                self.main.post(new Runnable() {
                    @Override
                    public void run() {
                        done.done(v, err);
                    }
                });
            }
        });
    }
}
