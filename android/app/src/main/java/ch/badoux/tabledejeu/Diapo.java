package ch.badoux.tabledejeu;

import android.app.Activity;
import android.os.Build;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.android.gms.nearby.Nearby;
import com.google.android.gms.nearby.connection.BandwidthInfo;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.ConnectionResolution;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadCallback;
import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.Strategy;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/** Commande du diaporama depuis la page web (window.DiapoNative). */
final class Diapo {
    private final Activity act;
    private final WebView web;
    private final ConnectionsClient cc;
    private String peer = null, peerName = "", detail = "", link = "";
    private boolean searching = false, wanted = false, connecting = false;
    private final Set<String> got = new HashSet<>();              // images confirmées par la tablette Diaporama
    private final Map<String, Long> inflight = new HashMap<>();    // en cours d'envoi
    private final Map<String, Long> preloads = new HashMap<>();    // préchargements en cours : id -> payload

    Diapo(Activity a, WebView w) { act = a; web = w; cc = Nearby.getConnectionsClient(a); }

    private void emit(String t, String extra) {
        String json = "{\"t\":\"" + t + "\",\"connected\":" + (peer != null) + ",\"searching\":" + searching
            + ",\"name\":" + JSONObject.quote(peerName) + ",\"detail\":" + JSONObject.quote(detail) + ",\"link\":" + JSONObject.quote(link)
            + ",\"diag\":" + JSONObject.quote(Perms.diag(act)) + (extra == null ? "" : "," + extra) + "}";
        act.runOnUiThread(() -> web.evaluateJavascript("window.diapoEvent&&window.diapoEvent(" + JSONObject.quote(json) + ")", null));
    }

    @JavascriptInterface public String state() {
        return "{\"connected\":" + (peer != null) + ",\"searching\":" + searching + ",\"name\":" + JSONObject.quote(peerName)
            + ",\"detail\":" + JSONObject.quote(detail) + ",\"diag\":" + JSONObject.quote(Perms.diag(act)) + "}";
    }
    @JavascriptInterface public String diag() { return Perms.diag(act); }

    @JavascriptInterface public void connect() {
        wanted = true;
        act.runOnUiThread(() -> { if (Perms.ensure(act)) discover(); });
    }

    /** Appelé par MainActivity quand les autorisations viennent d'être accordées (ou refusées). */
    void onPermissions(boolean ok) {
        if (ok && wanted) discover();
        else if (!ok) { wanted = false; detail = "Autorisations refusées. Dans Paramètres > Applications > Table de jeu > Autorisations, autorisez « Appareils à proximité » et « Position » (précise)."; emit("state", null); }
    }

    private void discover() {
        if (peer != null || searching) { emit("state", null); return; }
        searching = true; detail = "Recherche en cours… aucune tablette Diaporama trouvée pour l'instant."; emit("state", null);
        DiscoveryOptions o = new DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build();
        cc.startDiscovery(EcranActivity.SERVICE, found, o).addOnFailureListener(e -> {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains(String.valueOf(ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING))) return;
            searching = false;
            detail = "La recherche n'a pas pu démarrer : " + Perms.code(e);
            emit("state", null);
        });
    }

    private final EndpointDiscoveryCallback found = new EndpointDiscoveryCallback() {
        @Override public void onEndpointFound(String id, DiscoveredEndpointInfo info) {
            if (peer != null || connecting || !EcranActivity.SERVICE.equals(info.getServiceId())) return;
            connecting = true; peerName = info.getEndpointName();
            detail = "Tablette trouvée : « " + peerName + " ». Connexion…"; emit("state", null);
            cc.requestConnection(Build.MODEL, id, life).addOnFailureListener(e -> {
                connecting = false; detail = "La connexion à « " + peerName + " » a échoué : " + Perms.code(e) + ". Nouvel essai automatique…"; emit("state", null);
            });
        }
        @Override public void onEndpointLost(String id) { }
    };

    private final ConnectionLifecycleCallback life = new ConnectionLifecycleCallback() {
        @Override public void onConnectionInitiated(String id, ConnectionInfo info) {
            peerName = info.getEndpointName();
            cc.acceptConnection(id, new PayloadCallback() {
                @Override public void onPayloadReceived(String e, Payload p) {
                    if (p.getType() != Payload.Type.BYTES) return;
                    try {
                        JSONObject j = new JSONObject(new String(p.asBytes(), StandardCharsets.UTF_8));
                        String t = j.optString("t"), id = j.optString("id");
                        synchronized (Diapo.this) {
                            if ("got".equals(t)) { got.add(id); inflight.remove(id); preloads.remove(id); }
                            else if ("shown".equals(t)) { emit("shown", "\"id\":" + JSONObject.quote(id)); }
                            else if ("peek".equals(t)) { emit("peek", "\"id\":" + JSONObject.quote(id)); }
                            else if ("need".equals(t)) { got.remove(id); inflight.remove(id); emit("need", "\"id\":" + JSONObject.quote(id)); }
                        }
                    } catch (Exception ignored) { }
                }
                @Override public void onPayloadTransferUpdate(String e, PayloadTransferUpdate u) { }
            });
        }
        @Override public void onConnectionResult(String id, ConnectionResolution r) {
            connecting = false;
            if (r.getStatus().getStatusCode() == ConnectionsStatusCodes.STATUS_OK) {
                peer = id; clearSent(); cc.stopDiscovery(); searching = false; detail = ""; emit("state", null);
            } else { detail = "Connexion refusée : " + ConnectionsStatusCodes.getStatusCodeString(r.getStatus().getStatusCode()); emit("state", null); }
        }
        @Override public void onBandwidthChanged(String id, BandwidthInfo b) {
            int q = b.getQuality();
            link = q == BandwidthInfo.Quality.HIGH ? "liaison rapide (Wi-Fi direct)" : q == BandwidthInfo.Quality.MEDIUM ? "liaison moyenne" : "liaison lente (Bluetooth seul)";
            emit("state", null);
        }
        @Override public void onDisconnected(String id) {
            link = "";
            peer = null; clearSent(); emit("state", null);
            if (wanted) { searching = false; discover(); }   // reconnexion automatique
        }
    };

    @JavascriptInterface public void disconnect() {
        wanted = false;
        try { cc.stopDiscovery(); cc.stopAllEndpoints(); } catch (Exception ignored) { }
        peer = null; searching = false; connecting = false; clearSent(); detail = ""; emit("state", null);
    }

    private synchronized void clearSent() { got.clear(); inflight.clear(); preloads.clear(); }

    /** Une image est demandée : on annule les préchargements en cours pour libérer la liaison. */
    private synchronized void cancelPreloads(String keep) {
        for (Map.Entry<String, Long> e : new HashMap<>(preloads).entrySet()) {
            if (e.getKey().equals(keep)) continue;
            try { cc.cancelPayload(e.getValue()); } catch (Exception ignored) { }
            preloads.remove(e.getKey()); inflight.remove(e.getKey());
        }
    }

    @JavascriptInterface public synchronized boolean acked(String id) { return got.contains(id); }

    /** Déjà reçue, ou en cours d'envoi depuis moins de 30 s. */
    @JavascriptInterface public synchronized boolean has(String id) {
        if (got.contains(id)) return true;
        Long t = inflight.get(id);
        return t != null && System.currentTimeMillis() - t < 30000;
    }

    private void bytes(String json) { String to = peer; if (to != null) cc.sendPayload(to, Payload.fromBytes(json.getBytes(StandardCharsets.UTF_8))); }

    /** Envoie l'image (JPEG en base64) avec son identifiant dans le même flux ; show=true l'affiche à l'arrivée. */
    @JavascriptInterface public boolean send(String id, String b64, boolean show) {
        String to = peer;
        if (to == null) return false;
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DataOutputStream d = new DataOutputStream(bo);
            d.writeUTF(id);
            d.write(Base64.decode(b64, Base64.DEFAULT));
            d.flush();
            if (show) cancelPreloads(id);
            Payload pl = Payload.fromStream(new ByteArrayInputStream(bo.toByteArray()));
            synchronized (this) { inflight.put(id, System.currentTimeMillis()); if (!show) preloads.put(id, pl.getId()); }
            if (show) bytes("{\"t\":\"show\",\"id\":" + JSONObject.quote(id) + "}");
            cc.sendPayload(to, pl);
            return true;
        } catch (Exception e) {
            emit("error", "\"msg\":" + JSONObject.quote("Envoi impossible : " + e.getMessage()));
            return false;
        }
    }

    @JavascriptInterface public void show(String id) { cancelPreloads(id); bytes("{\"t\":\"show\",\"id\":" + JSONObject.quote(id) + "}"); }
    @JavascriptInterface public void black() { bytes("{\"t\":\"black\"}"); }

    void destroy() { try { cc.stopDiscovery(); cc.stopAllEndpoints(); } catch (Exception ignored) { } }
}
