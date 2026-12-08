package ch.badoux.tabledejeu;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Explorateur de fichiers pour l'interface web : liste les dossiers de la tablette
 * (Musique, Images, Téléchargements…) et lit les fichiers choisis, morceau par morceau.
 * Lecture seule, limitée à la mémoire de la tablette.
 */
public class Fichiers {
    static final int REQUEST = 77;
    private static final int MAX_CHUNK = 4 * 1024 * 1024;
    private final Activity act;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long attenteJusqua = 0;

    Fichiers(Activity a) { act = a; }

    private static File racine() { return Environment.getExternalStorageDirectory(); }

    /** Le chemin demandé, seulement s'il est bien dans la mémoire de la tablette. */
    private static File sur(String chemin) {
        try {
            File base = racine().getCanonicalFile();
            File f = (chemin == null || chemin.isEmpty()) ? base : new File(chemin).getCanonicalFile();
            String b = base.getPath(), p = f.getPath();
            if (p.equals(b) || p.startsWith(b + "/")) return f;
        } catch (Exception ignored) { }
        return null;
    }

    @JavascriptInterface public boolean acces() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return act.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Ouvre la page d'autorisation, puis ramène automatiquement à l'application dès que c'est accordé. */
    @JavascriptInterface public void demander() {
        act.runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    act.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + act.getPackageName())));
                } catch (Exception e) {
                    try { act.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                    catch (Exception ignored) { }
                }
                attenteJusqua = System.currentTimeMillis() + 3 * 60 * 1000;
                ui.postDelayed(this::surveiller, 700);
            } else {
                act.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST);
            }
        });
    }

    private void surveiller() {
        if (acces()) {
            try {
                Intent i = new Intent(act, act.getClass());
                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                act.startActivity(i);
            } catch (Exception ignored) { }
            return;
        }
        if (System.currentTimeMillis() < attenteJusqua) ui.postDelayed(this::surveiller, 700);
    }

    @JavascriptInterface public String racineChemin() { return racine().getAbsolutePath(); }

    /** {"ok":true,"path":…,"parent":…|null,"items":[{"n":nom,"d":dossier,"s":taille,"m":date}]} */
    @JavascriptInterface public String lister(String chemin) {
        JSONObject r = new JSONObject();
        try {
            File d = sur(chemin);
            if (d == null || !d.isDirectory()) { r.put("ok", false); r.put("err", "introuvable"); return r.toString(); }
            File base = racine().getCanonicalFile();
            r.put("ok", true);
            r.put("path", d.getPath());
            r.put("parent", d.equals(base) ? JSONObject.NULL : d.getParent());
            JSONArray items = new JSONArray();
            File[] l = d.listFiles();
            if (l == null) { r.put("ok", false); r.put("err", "acces"); return r.toString(); }
            Arrays.sort(l, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : l) {
                if (f.getName().startsWith(".") || f.isHidden()) continue;
                JSONObject o = new JSONObject();
                o.put("n", f.getName());
                o.put("d", f.isDirectory());
                if (f.isFile()) { o.put("s", f.length()); o.put("m", f.lastModified()); }
                items.put(o);
            }
            r.put("items", items);
        } catch (Exception e) {
            try { r.put("ok", false); r.put("err", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
        }
        return r.toString();
    }

    @JavascriptInterface public boolean existe(String chemin) {
        File f = sur(chemin);
        return f != null && f.isDirectory();
    }

    /** Un morceau du fichier, en base64 ; "" à la fin ou en cas d'erreur. */
    @JavascriptInterface public String lire(String chemin, double debut, int longueur) {
        File f = sur(chemin);
        if (f == null || !f.isFile()) return "";
        int n = Math.max(0, Math.min(longueur, MAX_CHUNK));
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long off = (long) debut;
            if (off >= raf.length()) return "";
            raf.seek(off);
            byte[] buf = new byte[(int) Math.min(n, raf.length() - off)];
            raf.readFully(buf);
            return Base64.encodeToString(buf, Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }
}
