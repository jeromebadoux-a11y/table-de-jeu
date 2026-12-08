package ch.badoux.tabledejeu;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vérifie et installe les nouvelles versions de l'application Android (les deux écrans). */
final class Updater {
    private static final String RELEASE_API = "https://api.github.com/repos/jeromebadoux-a11y/table-de-jeu/releases/latest";
    private static final String APK_URL = "https://github.com/jeromebadoux-a11y/table-de-jeu/releases/latest/download/" + BuildConfig.APK;
    private static final String INSTALL_ACTION = "ch.badoux.tabledejeu.INSTALL_STATUS";
    private final Activity act;
    private final Class<?> target;
    private long lastCheck = 0;
    private boolean asked = false;

    Updater(Activity a, Class<?> t) { act = a; target = t; }

    void onResume() {
        if (pendingInstall && Build.VERSION.SDK_INT >= 26 && act.getPackageManager().canRequestPackageInstalls()) { pendingInstall = false; startUpdate(); }
        else checkUpdate();
    }

    private int myVersion() {
        try {
            android.content.pm.PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        }
        catch (Exception e) { return Integer.MAX_VALUE; }
    }

    private void checkUpdate() {
        long now = System.currentTimeMillis();
        if (asked || now - lastCheck < 30 * 60 * 1000) return;
        lastCheck = now;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASE_API).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                String json; try (InputStream in = c.getInputStream(); Scanner sc = new Scanner(in, "UTF-8").useDelimiter("\\A")) { json = sc.hasNext() ? sc.next() : ""; }
                Matcher m = Pattern.compile("\"tag_name\"\\s*:\\s*\"android-(\\d+)\"").matcher(json);
                if (!m.find()) return;
                int latest = Integer.parseInt(m.group(1));
                if (latest > myVersion()) act.runOnUiThread(() -> offerUpdate(latest));
            } catch (Exception ignored) { }
        }).start();
    }

    private void offerUpdate(int latest) {
        if (asked || act.isFinishing()) return;
        asked = true;
        new AlertDialog.Builder(act)
            .setTitle("Nouvelle version de l'application")
            .setMessage("Une mise à jour de " + act.getString(R.string.app_name) + " est disponible (version 1.0." + latest + "). Vos réglages et vos fichiers sont conservés.")
            .setPositiveButton("Installer", (d, w) -> startUpdate())
            .setNegativeButton("Plus tard", null)
            .show();
    }

    private void startUpdate() {
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(act, "Autorisez " + act.getString(R.string.app_name) + " à installer des applications, puis revenez : l'installation reprendra.", Toast.LENGTH_LONG).show();
            pendingInstall = true;
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName())));
            return;
        }
        Toast.makeText(act, "Téléchargement de la mise à jour…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                PackageInstaller pi = act.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int id = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(id)) {
                    HttpURLConnection c = (HttpURLConnection) new URL(APK_URL).openConnection();
                    c.setInstanceFollowRedirects(true); c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("app", 0, -1)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        session.fsync(out);
                    }
                    Intent cb = new Intent(act, target).setAction(INSTALL_ACTION);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent p = PendingIntent.getActivity(act, 0, cb, flags);
                    session.commit(p.getIntentSender());
                }
            } catch (Exception e) {
                act.runOnUiThread(() -> { asked = false; fallback("La mise à jour n'a pas pu être téléchargée (" + e.getMessage() + ")."); });
            }
        }).start();
    }
    private boolean pendingInstall = false;

    /** Si l'installation intégrée échoue : proposer le téléchargement par le navigateur (méthode manuelle). */
    private void fallback(String msg) {
        if (act.isFinishing()) return;
        new AlertDialog.Builder(act)
            .setTitle("Mise à jour")
            .setMessage(msg + "\n\nVous pouvez la télécharger avec le navigateur, puis ouvrir le fichier pour l'installer.")
            .setPositiveButton("Télécharger", (d, w) -> {
                try { act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL))); } catch (Exception ignored) { }
            })
            .setNegativeButton("Fermer", null)
            .show();
    }

    void handleIntent(Intent i) {
        if (i == null || !INSTALL_ACTION.equals(i.getAction())) return;
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) act.startActivity(confirm);
        } else if (status != PackageInstaller.STATUS_SUCCESS && status != -999) {
            asked = false;
            String why;
            switch (status) {
                case PackageInstaller.STATUS_FAILURE_ABORTED: why = "installation annulée (sur Samsung, vérifiez que le « Bloqueur automatique » est désactivé : Paramètres > Sécurité et confidentialité)"; break;
                case PackageInstaller.STATUS_FAILURE_BLOCKED: why = "installation bloquée par la tablette (sur Samsung : « Bloqueur automatique », dans Paramètres > Sécurité et confidentialité) ou par Play Protect"; break;
                case PackageInstaller.STATUS_FAILURE_CONFLICT: why = "conflit avec la version installée"; break;
                case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: why = "fichier incompatible avec cette tablette"; break;
                case PackageInstaller.STATUS_FAILURE_INVALID: why = "fichier téléchargé invalide"; break;
                case PackageInstaller.STATUS_FAILURE_STORAGE: why = "pas assez de place"; break;
                default: why = "échec (" + status + ")";
            }
            String detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            fallback("La mise à jour n'a pas abouti : " + why + (detail != null ? "\n\n" + detail : "") + ".");
        }
    }

}
