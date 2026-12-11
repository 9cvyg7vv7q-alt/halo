package app.halotv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONObject;

/** Asks for the Xtream server, user name and password, and checks them with the server. */
public class LoginActivity extends Activity {
    private EditText server;
    private EditText user;
    private EditText pass;
    private TextView button;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        server = findViewById(R.id.server);
        user = findViewById(R.id.user);
        pass = findViewById(R.id.pass);
        button = findViewById(R.id.connect);
        status = findViewById(R.id.status);

        Store store = App.store();
        server.setText(store.server());
        user.setText(store.user());
        pass.setText(store.pass());

        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                connect();
            }
        });
        pass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                connect();
                return false;
            }
        });
        server.requestFocus();
    }

    private void connect() {
        String sv = server.getText().toString().trim();
        String u = user.getText().toString().trim();
        String p = pass.getText().toString().trim();

        // A full playlist link (…/get.php?username=…&password=…) can be pasted in the first field.
        if (sv.contains("username=") && sv.contains("password=")) {
            Uri link = Uri.parse(sv.matches("(?i)^https?://.*") ? sv : "http://" + sv);
            String qu = link.getQueryParameter("username");
            String qp = link.getQueryParameter("password");
            if (qu != null && qp != null) {
                u = qu;
                p = qp;
                user.setText(u);
                pass.setText(p);
            }
        }
        sv = XtreamApi.normalizeServer(sv);
        if (sv.isEmpty() || u.isEmpty() || p.isEmpty()) {
            status.setText("Remplis les trois champs.");
            return;
        }
        server.setText(sv);

        button.setEnabled(false);
        status.setText("Connexion…");
        final XtreamApi api = new XtreamApi(sv, u, p);
        App.async(new App.Job<JSONObject>() {
            @Override
            public JSONObject run() throws Exception {
                return api.authenticate();
            }
        }, new App.Done<JSONObject>() {
            @Override
            public void done(JSONObject root, Exception error) {
                if (isDestroyed()) return;
                button.setEnabled(true);
                if (error != null) {
                    status.setText("Connexion impossible : " + Ui.msg(error) + ".");
                    return;
                }
                App.store().saveAccount(api.base, api.user, api.pass);
                App.reset();
                startActivity(new Intent(LoginActivity.this, MainActivity.class));
                finish();
            }
        });
    }
}
