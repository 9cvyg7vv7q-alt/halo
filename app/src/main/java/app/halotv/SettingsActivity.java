package app.halotv;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** Account details, live stream format, history, log out. */
public class SettingsActivity extends Activity {
    private TextView account;
    private TextView format;
    private TextView uhd;
    private TextView audio;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        account = findViewById(R.id.account);
        format = findViewById(R.id.format);
        uhd = findViewById(R.id.uhd);
        audio = findViewById(R.id.audio);
        TextView reload = findViewById(R.id.reload);
        TextView history = findViewById(R.id.history);
        TextView logout = findViewById(R.id.logout);
        TextView version = findViewById(R.id.version);

        final Store store = App.store();
        final String base = "Serveur : " + store.server() + "\nUtilisateur : " + store.user();
        account.setText(base + "\nVérification du compte…");

        format.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setLiveFormat("ts".equals(store.liveFormat()) ? "m3u8" : "ts");
                showFormat();
            }
        });
        uhd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setHide4k(!store.hide4k());
                // The home shelves were computed with the previous choice.
                store.clearFeed();
                showOptions();
            }
        });
        audio.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setSoftwareAudio(!store.softwareAudio());
                showOptions();
            }
        });
        reload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Forgets the copy kept on the device; it is downloaded again in the background.
                Catalog.clear();
                store.clearFeed();
                Catalog.warm();
                Ui.toast(SettingsActivity.this, "Catalogue en cours de mise à jour");
            }
        });
        history.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearHistory();
                Ui.toast(SettingsActivity.this, "Reprises, épisodes vus et chaînes récentes effacés");
            }
        });
        logout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearAccount();
                App.reset();
                Intent i = new Intent(SettingsActivity.this, LoginActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(i);
                finish();
            }
        });
        showFormat();
        showOptions();
        format.requestFocus();

        try {
            version.setText("Halo TV " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (PackageManager.NameNotFoundException e) {
            version.setText("Halo TV");
        }

        App.async(new App.Job<JSONObject>() {
            @Override
            public JSONObject run() throws Exception {
                return App.api().authenticate();
            }
        }, new App.Done<JSONObject>() {
            @Override
            public void done(JSONObject root, Exception error) {
                if (isDestroyed()) return;
                if (error != null) {
                    account.setText(base + "\nCompte : vérification impossible (" + Ui.msg(error) + ")");
                    return;
                }
                JSONObject info = root.optJSONObject("user_info");
                StringBuilder sb = new StringBuilder(base);
                if (info != null) {
                    String state = info.isNull("status") ? "" : info.optString("status", "");
                    if (!state.isEmpty()) sb.append("\nStatut : ").append(state);
                    sb.append("\nExpiration : ").append(expiry(info));
                    String max = info.isNull("max_connections") ? "" : info.optString("max_connections", "");
                    String active = info.isNull("active_cons") ? "" : info.optString("active_cons", "");
                    if (!max.isEmpty()) {
                        sb.append("\nConnexions : ").append(active.isEmpty() ? "0" : active).append(" / ").append(max);
                    }
                }
                account.setText(sb.toString());
            }
        });
    }

    private void showFormat() {
        boolean ts = "ts".equals(App.store().liveFormat());
        format.setText("Flux TV en direct : " + (ts ? "TS (par défaut)" : "HLS (m3u8)"));
    }

    private void showOptions() {
        Store store = App.store();
        uhd.setText("Contenus 4K : " + (store.hide4k() ? "masqués" : "affichés")
                + (Catalog.deviceDecodes4k() ? "" : "  (cet appareil ne décode pas la 4K)"));
        audio.setText("Décodage du son : " + (store.softwareAudio()
                ? "logiciel pour tout (à essayer si un film reste muet)" : "automatique"));
    }

    private static String expiry(JSONObject info) {
        if (info.isNull("exp_date")) return "illimitée";
        try {
            long seconds = Long.parseLong(info.optString("exp_date", "").trim());
            return DateFormat.getDateInstance(DateFormat.LONG, Locale.FRANCE).format(new Date(seconds * 1000));
        } catch (NumberFormatException e) {
            return "inconnue";
        }
    }
}
