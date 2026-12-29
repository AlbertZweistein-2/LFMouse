package io.github.albertzweistein2.lfmouse;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.os.Handler;
import android.util.Log;
import java.util.LinkedHashSet;
import java.util.Set;

/** Registers the phone as a regular Bluetooth mouse and keyboard. No software needed on the computer. */
@SuppressLint("MissingPermission")
final class Bluetooth implements Out {
    private static final byte[] DESCRIPTOR = hex(
        "05010902A101850109 01A100 0509190129031500250195037501 8102 95017505 8103"
        + "0501 0930 0931 16018026FF7F 7510 9502 8106 0938 1581257F 7508 9501 8106 C0C0"
        + "05010906A1018502 0507 19E029E7 15002501 75019508 8102 95017508 8103 95067508 150025 65 0507 19002965 8100 C0");

    private final Handler handler;
    private final BluetoothAdapter adapter;
    private final Set<Integer> keys = new LinkedHashSet<>();
    private final String wanted;
    private final java.util.function.Consumer<String> remember;
    private BluetoothHidDevice hid;
    private volatile BluetoothDevice host;
    private volatile int state = R.string.bt_starting;
    private final String name, about;
    private int buttons, tries, refusals;
    private double restX, restY, slowest;
    private int sent, refused;
    private boolean closed, registered;

    private static byte[] hex(String s) {
        s = s.replace(" ", "");
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** All calls run on handler. wanted = address of the last connected computer, or null. */
    Bluetooth(Context c, Handler handler, String wanted, java.util.function.Consumer<String> remember) {
        name = c.getString(R.string.app_name); about = c.getString(R.string.bt_service);
        this.handler = handler; this.wanted = wanted; this.remember = remember;
        adapter = ((BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
        if (adapter == null || !adapter.isEnabled()) { state = R.string.bt_off; return; }
        boolean ok = adapter.getProfileProxy(c, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int p, BluetoothProfile x) { handler.post(() -> register((BluetoothHidDevice) x)); }
            @Override public void onServiceDisconnected(int p) { handler.post(() -> { hid = null; host = null; state = R.string.bt_lost; }); }
        }, BluetoothProfile.HID_DEVICE);
        if (!ok) state = R.string.bt_unsupported;
    }

    private void register(BluetoothHidDevice h) {
        if (closed) { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, h); return; }
        hid = h;
        boolean ok = h.registerApp(new BluetoothHidDeviceAppSdpSettings(name, about, name, BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR),
            null, null, handler::post, new BluetoothHidDevice.Callback() {
                @Override public void onAppStatusChanged(BluetoothDevice d, boolean on) {
                    Log.i(MainActivity.TAG, "Bluetooth registered " + on);
                    registered = on;
                    if (!on) { host = null; state = R.string.bt_lost; return; }
                    state = R.string.bt_pair;
                    reconnect();
                }
                @Override public void onConnectionStateChanged(BluetoothDevice d, int s) {
                    Log.i(MainActivity.TAG, "Bluetooth connection " + s);
                    if (s == BluetoothProfile.STATE_CONNECTED) { host = d; tries = 0; state = R.string.bt_connected; remember.accept(d.getAddress()); }
                    else if (s == BluetoothProfile.STATE_CONNECTING) state = R.string.bt_connecting;
                    else if (s == BluetoothProfile.STATE_DISCONNECTED) {
                        host = null; keys.clear(); buttons = 0; state = R.string.bt_disconnected;
                        if (!closed && tries++ < 5) handler.postDelayed(Bluetooth.this::reconnect, 3000);
                    }
                }
                @Override public void onGetReport(BluetoothDevice d, byte type, byte id, int size) {
                    if (id == 2) hid.replyReport(d, type, id, keyReport()); else hid.replyReport(d, type, id, new byte[6]);
                }
                @Override public void onSetReport(BluetoothDevice d, byte type, byte id, byte[] data) { hid.reportError(d, BluetoothHidDevice.ERROR_RSP_SUCCESS); }
            });
        if (!ok) { // after an app restart the old registration is sometimes not released yet
            state = R.string.bt_retry;
            h.unregisterApp();
            if (refusals++ < 8) handler.postDelayed(() -> { if (!closed && !registered) register(h); }, 1500);
        }
    }

    private void reconnect() {
        if (closed || !registered || host != null || wanted == null) return;
        for (BluetoothDevice d : adapter.getBondedDevices()) if (d.getAddress().equals(wanted)) hid.connect(d);
    }

    private boolean report(int id, byte[] data) {
        BluetoothDevice d = host;
        if (hid == null || d == null) return false;
        long t = System.nanoTime();
        boolean ok = hid.sendReport(d, id, data);
        slowest = Math.max(slowest, (System.nanoTime() - t) / 1e6);
        if (ok) sent++; else refused++;
        return ok;
    }

    /** For the log: sent, refused and slowest report since the last call. */
    String traffic() { String s = " · Bluetooth " + sent + "/" + refused + " max " + Math.round(slowest) + " ms"; sent = refused = 0; slowest = 0; return s; }

    private boolean mouse(int x, int y, int wheel) {
        return report(1, new byte[] { (byte) buttons, (byte) x, (byte) (x >> 8), (byte) y, (byte) (y >> 8), (byte) wheel });
    }

    private byte[] keyReport() {
        byte[] r = new byte[8]; int i = 2;
        for (int k : keys) if (i < 8) r[i++] = (byte) k;
        return r;
    }

    @Override public void move(double dx, double dy) {
        restX += dx; restY += dy;
        int x = (int) Math.max(-32767, Math.min(32767, restX)), y = (int) Math.max(-32767, Math.min(32767, restY));
        if ((x != 0 || y != 0) && mouse(x, y, 0)) { restX -= x; restY -= y; } // when congested, the distance is kept for the next report
        else if (host == null) restX = restY = 0;
    }
    @Override public void button(int b, boolean down) { if (down) buttons |= 1 << b; else buttons &= ~(1 << b); mouse(0, 0, 0); }
    @Override public void wheel(int n) { mouse(0, 0, Math.max(-127, Math.min(127, n))); }
    @Override public void key(int usage, boolean down) { if (down) keys.add(usage); else keys.remove(usage); report(2, keyReport()); }
    @Override public boolean connected() { return host != null; }
    @Override public int state() { return state; }

    @Override public void close() {
        closed = true;
        if (hid == null) return;
        buttons = 0; keys.clear(); mouse(0, 0, 0); report(2, keyReport());
        hid.unregisterApp();
        adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
        hid = null; host = null;
    }
}
