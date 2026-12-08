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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Base64;
import android.webkit.WebView;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
    private final WebView web;
    private long attenteJusqua = 0;
    private final ExecutorService miniPool = Executors.newSingleThreadExecutor();
    private final AtomicInteger miniLot = new AtomicInteger();

    Fichiers(Activity a, WebView w) { act = a; web = w; }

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

    /**
     * Miniatures des images : liste JSON de chemins ; chaque miniature (JPEG en base64) arrive par
     * window.fichiersMini(chemin, base64), fabriquée en arrière-plan. Un nouvel appel annule le lot précédent.
     */
    @JavascriptInterface public void miniatures(String listeJson, int taille) {
        final int lot = miniLot.incrementAndGet();
        final int px = Math.max(64, Math.min(taille, 600));
        final JSONArray l;
        try { l = new JSONArray(listeJson); } catch (Exception e) { return; }
        miniPool.execute(() -> {
            for (int k = 0; k < l.length(); k++) {
                if (miniLot.get() != lot) return;
                String chemin = l.optString(k);
                String b64 = miniature(chemin, px);
                if (miniLot.get() != lot) return;
                String js = "window.fichiersMini&&window.fichiersMini(" + JSONObject.quote(chemin) + ","
                    + JSONObject.quote(b64 == null ? "" : b64) + ")";
                act.runOnUiThread(() -> web.evaluateJavascript(js, null));
            }
        });
    }

    private static String miniature(String chemin, int px) {
        File f = sur(chemin);
        if (f == null || !f.isFile()) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int s = 1;
            while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = s;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), d);
            if (b == null) return null;
            float r = px / (float) Math.min(b.getWidth(), b.getHeight());
            Matrix m = new Matrix();
            if (r < 1) m.postScale(r, r);
            int rot = 0;
            try {
                int or = new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                rot = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            } catch (Exception ignored) { }
            if (rot != 0) m.postRotate(rot);
            Bitmap t = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (t != b) b.recycle();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.JPEG, 75, out);
            t.recycle();
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) { return null; }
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
