package ch.badoux.tabledejeu;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import com.google.android.gms.nearby.Nearby;
import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.ConnectionResolution;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadCallback;
import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.Strategy;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/** Écran des joueurs : affiche en plein écran les images envoyées par la tablette de contrôle. */
public class EcranActivity extends Activity {
    static final String SERVICE = "ch.badoux.tabledejeu.diapo";

    private ConnectionsClient cc;
    private Updater updater;
    private ImageView img;
    private TextView msg;
    private String peer = null;
    private String showing = null;     // image à afficher (peut arriver avant le fichier)
    private boolean black = false;
    private final Set<String> receiving = Collections.synchronizedSet(new HashSet<>());
    private Bitmap current = null;
    private final List<String> history = new ArrayList<>();   // images déjà affichées par le MJ, dans l'ordre
    private boolean byPlayer = false;                          // affichage demandé par un glissement des joueurs

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        updater = new Updater(this, EcranActivity.class);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundColor(Color.BLACK);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));
        msg = new TextView(this);
        msg.setTextColor(Color.parseColor("#c9d3dc"));
        msg.setTextSize(24);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(60, 60, 60, 60);
        root.addView(msg, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        root.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; boolean done;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: sx = e.getX(); sy = e.getY(); done = false; return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        float dx = e.getX() - sx, dy = e.getY() - sy;
                        if (!done && Math.abs(dx) > 80 && Math.abs(dx) > Math.abs(dy) * 1.3) { done = true; swipe(dx < 0 ? 1 : -1); }
                        return true;
                    default: return true;
                }
            }
        });
        immersive();
        cc = Nearby.getConnectionsClient(this);
        say("Diaporama\n\nDémarrage…\n\n" + Perms.diag(this));
        if (Perms.ensure(this)) advertise();
        updater.handleIntent(getIntent());
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code != Perms.REQUEST) return;
        if (Perms.allGranted(r)) advertise();
        else say("Diaporama\n\nAutorisations refusées.\nParamètres > Applications > Diaporama > Autorisations : autorisez « Appareils à proximité » et « Position » (précise), puis relancez l'application.\n\n" + Perms.diag(this));
    }

    private void say(String t) { runOnUiThread(() -> { msg.setText(t); msg.setVisibility(t == null ? View.GONE : View.VISIBLE); }); }

    private void advertise() {
        AdvertisingOptions o = new AdvertisingOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build();
        cc.startAdvertising(Build.MODEL, SERVICE, life, o)
            .addOnSuccessListener(v -> { if (peer == null && img.getDrawable() == null) say("Diaporama\n\nVisible sous le nom « " + Build.MODEL + " ».\nEn attente de la tablette de contrôle…\n\n" + Perms.diag(this)); })
            .addOnFailureListener(e -> {
                if (e.getMessage() != null && e.getMessage().contains(String.valueOf(ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING))) return;
                say("Diaporama\n\nImpossible de se rendre visible :\n" + Perms.code(e) + "\n\n" + Perms.diag(this));
            });
    }

    private final ConnectionLifecycleCallback life = new ConnectionLifecycleCallback() {
        @Override public void onConnectionInitiated(String id, ConnectionInfo info) {
            if (img.getDrawable() == null) say("Diaporama\n\nConnexion de « " + info.getEndpointName() + " »…");
            cc.acceptConnection(id, payloads);
        }
        @Override public void onConnectionResult(String id, ConnectionResolution res) {
            if (res.getStatus().getStatusCode() == ConnectionsStatusCodes.STATUS_OK) {
                peer = id; cc.stopAdvertising();
                if (img.getDrawable() == null && !black) say("Diaporama\n\nConnecté à la tablette de contrôle.");
            } else if (img.getDrawable() == null) {
                say("Diaporama\n\nConnexion refusée : " + ConnectionsStatusCodes.getStatusCodeString(res.getStatus().getStatusCode()) + "\nEn attente d'un nouvel essai…");
            }
        }
        @Override public void onDisconnected(String id) {
            peer = null;
            if (img.getDrawable() == null) say("Diaporama\n\nConnexion perdue. En attente de la tablette de contrôle…");
            advertise();
        }
    };

    private void reply(String json) {
        String to = peer;
        if (to != null) cc.sendPayload(to, Payload.fromBytes(json.getBytes(StandardCharsets.UTF_8)));
    }

    private final PayloadCallback payloads = new PayloadCallback() {
        @Override public void onPayloadReceived(String from, Payload p) {
            if (p.getType() == Payload.Type.BYTES) {
                try {
                    JSONObject j = new JSONObject(new String(p.asBytes(), StandardCharsets.UTF_8));
                    String t = j.optString("t");
                    if ("show".equals(t)) { black = false; byPlayer = false; showing = j.getString("id"); display(); }
                    else if ("black".equals(t)) { black = true; showing = null; reply("{\"t\":\"shown\",\"id\":\"__black\"}"); runOnUiThread(() -> { img.setImageDrawable(null); if (current != null) { current.recycle(); current = null; } say(null); }); }
                } catch (Exception ignored) { }
            } else if (p.getType() == Payload.Type.STREAM) {
                // L'image et son identifiant voyagent ensemble : plus de risque de les dissocier.
                new Thread(() -> receive(p)).start();
            }
        }
        @Override public void onPayloadTransferUpdate(String from, PayloadTransferUpdate u) { }
    };

    private void receive(Payload p) {
        String id = null;
        try (DataInputStream in = new DataInputStream(p.asStream().asInputStream())) {
            id = in.readUTF();
            receiving.add(id);
            File tmp = new File(getCacheDir(), "recu_" + System.nanoTime());
            try (OutputStream o = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            File out = fileFor(id);
            out.delete();
            if (!tmp.renameTo(out)) { tmp.delete(); throw new Exception("rename"); }
            receiving.remove(id);
            reply("{\"t\":\"got\",\"id\":" + JSONObject.quote(id) + "}");
            if (id.equals(showing)) display();
        } catch (Exception e) {
            if (id != null) { receiving.remove(id); reply("{\"t\":\"need\",\"id\":" + JSONObject.quote(id) + "}"); }
        }
    }

    private File fileFor(String id) { return new File(getCacheDir(), "diapo_" + id.replaceAll("[^A-Za-z0-9_-]", "_")); }

    /** Les joueurs passent d'une image déjà montrée par le MJ à l'autre. */
    private void swipe(int dir) {
        if (black || showing == null || history.isEmpty()) return;
        int i = history.indexOf(showing);
        if (i < 0) return;
        int n = i + dir;
        if (n < 0 || n >= history.size()) return;
        byPlayer = true;
        showing = history.get(n);
        display();
    }

    private void display() {
        String id = showing;
        if (id == null) return;
        File f = fileFor(id);
        if (!f.exists()) {
            // L'image est sans doute en route : display() sera rappelé à son arrivée.
            // Si rien n'est arrivé ni en cours au bout de 12 s, on la redemande.
            img.postDelayed(() -> {
                if (id.equals(showing) && !fileFor(id).exists() && !receiving.contains(id))
                    reply("{\"t\":\"need\",\"id\":" + JSONObject.quote(id) + "}");
            }, 12000);
            return;
        }
        new Thread(() -> {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= dm.widthPixels && o.outHeight / (s * 2) >= dm.heightPixels) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o);
            if (bm == null || !id.equals(showing)) return;
            runOnUiThread(() -> {
                if (!id.equals(showing)) { bm.recycle(); return; }
                say(null);
                Bitmap old = current;
                current = bm;
                img.animate().cancel();
                img.setAlpha(0.15f);
                img.setImageBitmap(bm);
                img.animate().alpha(1f).setDuration(250).start();
                if (old != null && old != bm) old.recycle();
                if (byPlayer) reply("{\"t\":\"peek\",\"id\":" + JSONObject.quote(id) + "}");
                else {
                    if (!history.contains(id)) history.add(id);
                    reply("{\"t\":\"shown\",\"id\":" + JSONObject.quote(id) + "}");
                }
            });
        }).start();
    }

    private void immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override protected void onResume() { super.onResume(); updater.onResume(); }
    @Override protected void onNewIntent(android.content.Intent i) { super.onNewIntent(i); setIntent(i); updater.handleIntent(i); }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    @Override protected void onDestroy() {
        try { cc.stopAdvertising(); cc.stopAllEndpoints(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
