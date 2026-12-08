package ch.badoux.tabledejeu;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

/** Autorisations nécessaires à Nearby Connections (Bluetooth + Wi-Fi direct, sans internet). */
final class Perms {
    static final int REQUEST = 77;

    static String[] needed() {
        List<String> l = new ArrayList<>();
        l.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 31) {
            l.add(Manifest.permission.BLUETOOTH_SCAN);
            l.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            l.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        return l.toArray(new String[0]);
    }

    static String[] missing(Activity a) {
        List<String> l = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 23) return new String[0];
        for (String p : needed()) if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) l.add(p);
        return l.toArray(new String[0]);
    }

    /** true si tout est déjà accordé ; sinon lance la demande et renvoie false. */
    static boolean ensure(Activity a) {
        String[] m = missing(a);
        if (m.length == 0) return true;
        a.requestPermissions(m, REQUEST);
        return false;
    }

    static boolean allGranted(int[] results) {
        if (results.length == 0) return false;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private Perms() { }
}
