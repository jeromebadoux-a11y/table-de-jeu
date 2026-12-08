package ch.badoux.tabledejeu;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.pm.PackageInstaller;
import android.provider.Settings;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Table de jeu : l'application web, en plein écran, sans navigateur autour. */
public class MainActivity extends Activity {
    private static final String URL = "https://jeromebadoux-a11y.github.io/table-de-jeu/";
    private static final int FILE_REQUEST = 42;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private static final String RELEASE_API = "https://api.github.com/repos/jeromebadoux-a11y/table-de-jeu/releases/latest";
    private static final String APK_URL = "https://github.com/jeromebadoux-a11y/table-de-jeu/releases/latest/download/table-de-jeu.apk";
    private static final String INSTALL_ACTION = "ch.badoux.tabledejeu.INSTALL_STATUS";
    private long lastCheck = 0;
    private boolean asked = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setStatusBarColor(Color.parseColor("#0d1218"));
        w.setNavigationBarColor(Color.parseColor("#0d1218"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0d1218"));
        setContentView(web);
        immersive();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setBuiltInZoomControls(false);
        s.setSupportZoom(false);
        s.setUserAgentString(s.getUserAgentString() + " TableDeJeuApp/1");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u.toString().startsWith(URL)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                // Aucun filtre de type : certains fichiers téléchargés (Dropbox, navigateur) ont un type
                // générique et seraient grisés, impossibles à toucher. L'application vérifie elle-même.
                i.setType("*/*");
                boolean pdf = false;
                for (String t : p.getAcceptTypes()) if (t != null && t.contains("pdf")) pdf = true;
                // Les types reconnus, plus le type générique « Fichier » (octet-stream) des fichiers téléchargés.
                i.putExtra(Intent.EXTRA_MIME_TYPES, pdf
                    ? new String[]{"application/pdf", "application/x-pdf", "application/octet-stream"}
                    : new String[]{"audio/*", "application/ogg", "application/octet-stream"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(i, FILE_REQUEST); }
                catch (Exception e) { fileCallback = null; return false; }
                return true;
            }
        });

        if (state != null) web.restoreState(state);
        else web.loadUrl(URL);
        handleInstallIntent(getIntent());
    }

    /* ---------- mise à jour de l'application Android elle-même ---------- */
    private int myVersion() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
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
                if (latest > myVersion()) runOnUiThread(() -> offerUpdate(latest));
            } catch (Exception ignored) { }
        }).start();
    }

    private void offerUpdate(int latest) {
        if (asked || isFinishing()) return;
        asked = true;
        new AlertDialog.Builder(this)
            .setTitle("Nouvelle version de l'application")
            .setMessage("Une mise à jour de Table de jeu est disponible (version 1.0." + latest + "). Vos scénarios, sons et PDF sont conservés.")
            .setPositiveButton("Installer", (d, w) -> startUpdate())
            .setNegativeButton("Plus tard", null)
            .show();
    }

    private void startUpdate() {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "Autorisez Table de jeu à installer des applications, puis revenez : l'installation reprendra.", Toast.LENGTH_LONG).show();
            pendingInstall = true;
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        Toast.makeText(this, "Téléchargement de la mise à jour…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                PackageInstaller pi = getPackageManager().getPackageInstaller();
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
                    Intent cb = new Intent(this, MainActivity.class).setAction(INSTALL_ACTION);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent p = PendingIntent.getActivity(this, 0, cb, flags);
                    session.commit(p.getIntentSender());
                }
            } catch (Exception e) {
                runOnUiThread(() -> { asked = false; Toast.makeText(this, "La mise à jour n'a pas pu être téléchargée.", Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }
    private boolean pendingInstall = false;

    private void handleInstallIntent(Intent i) {
        if (i == null || !INSTALL_ACTION.equals(i.getAction())) return;
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (status != PackageInstaller.STATUS_SUCCESS && status != -999) {
            asked = false;
            Toast.makeText(this, "Mise à jour annulée.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); handleInstallIntent(i); }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != FILE_REQUEST || fileCallback == null) { super.onActivityResult(req, res, data); return; }
        Uri[] out = null;
        if (res == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                out = new Uri[clip.getItemCount()];
                for (int k = 0; k < clip.getItemCount(); k++) out[k] = clip.getItemAt(k).getUri();
            } else if (data.getData() != null) out = new Uri[]{data.getData()};
        }
        fileCallback.onReceiveValue(out);
        fileCallback = null;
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

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() {
        super.onResume(); web.onResume();
        if (pendingInstall && Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) { pendingInstall = false; startUpdate(); }
        else checkUpdate();
    }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else moveTaskToBack(true); }
}
