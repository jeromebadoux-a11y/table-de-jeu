package ch.badoux.tabledejeu;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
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

    private static String nom(String p) {
        if (p.endsWith("FINE_LOCATION")) return "Position précise";
        if (p.endsWith("NEARBY_WIFI_DEVICES") || p.startsWith("android.permission.BLUETOOTH")) return "Appareils à proximité";
        return p;
    }

    /** Une ligne lisible : réglages et autorisations qui manquent. */
    static String diag(Activity a) {
        StringBuilder b = new StringBuilder();
        try { BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter(); b.append("Bluetooth : ").append(bt != null && bt.isEnabled() ? "oui" : "NON"); }
        catch (Exception e) { b.append("Bluetooth : ?"); }
        try { WifiManager w = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE); b.append(" · Wi-Fi : ").append(w != null && w.isWifiEnabled() ? "oui" : "NON"); }
        catch (Exception e) { b.append(" · Wi-Fi : ?"); }
        try {
            LocationManager l = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);
            boolean on = Build.VERSION.SDK_INT >= 28 ? l.isLocationEnabled() : l.isProviderEnabled(LocationManager.GPS_PROVIDER) || l.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
            b.append(" · Localisation : ").append(on ? "oui" : "NON");
        } catch (Exception e) { b.append(" · Localisation : ?"); }
        String[] m = missing(a);
        if (m.length == 0) b.append(" · Autorisations : OK");
        else {
            java.util.LinkedHashSet<String> n = new java.util.LinkedHashSet<>();
            for (String p : m) n.add(nom(p));
            b.append(" · Autorisations manquantes : ").append(android.text.TextUtils.join(", ", n));
        }
        return b.toString();
    }

    static String code(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        try {
            java.util.regex.Matcher x = java.util.regex.Pattern.compile("^(\\d+)").matcher(m.trim());
            if (x.find()) return com.google.android.gms.nearby.connection.ConnectionsStatusCodes.getStatusCodeString(Integer.parseInt(x.group(1))) + " (" + m + ")";
        } catch (Exception ignored) { }
        return m;
    }

    private Perms() { }
}
