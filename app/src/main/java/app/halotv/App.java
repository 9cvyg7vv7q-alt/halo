package app.halotv;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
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

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    /** For the jobs that may wait a long time for the whole catalogue, so they never hold up the rest. */
    private final ExecutorService slow = Executors.newFixedThreadPool(2);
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
        playlist = null;
        Catalog.clear();
    }

    /** Private folder of the app on the device. */
    static File dir() {
        return self == null ? null : self.getFilesDir();
    }

    static Handler main() {
        return self.main;
    }

    /** Runs the job on a background thread, then hands the result to the main thread. */
    static <T> void async(Job<T> job, Done<T> done) {
        run(self.io, job, done);
    }

    /** Same, for a job that reads the whole catalogue (Catalog.all or Catalog.fresh). */
    static <T> void asyncCatalog(Job<T> job, Done<T> done) {
        run(self.slow, job, done);
    }

    private static <T> void run(ExecutorService pool, final Job<T> job, final Done<T> done) {
        pool.execute(new Runnable() {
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
