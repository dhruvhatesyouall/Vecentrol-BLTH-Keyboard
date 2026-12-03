package app.vecentrol.board;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

@SuppressLint("MissingPermission") // MainActivity starts the controller after Nearby devices permission.
final class BoardHid {
    interface Listener {
        void onReady();
        void onConnected(String name);
        void onIdle(String message);
        void onProblem(String message);
        void onInputError(String message);
    }

    private static final long KEY_INTERVAL_MS = 12;
    private static final int MAX_QUEUED_REPORTS = 1024;
    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<byte[]> reports = new ArrayDeque<>();

    final BluetoothAdapter adapter;
    private BluetoothHidDevice profile;
    private BluetoothDevice host;
    private BluetoothDevice requestedHost;
    private long pairingUntil;
    private boolean registered;
    private boolean stopped;
    private boolean pumping;
    private boolean capsLock;
    private boolean allowConnection;
    private byte[] lastReport = KeyboardReports.RELEASED;

    BoardHid(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    private final Runnable connectionTimeout = this::onConnectionTimeout;

    private void onConnectionTimeout() {
        BluetoothDevice pending = requestedHost;
        requestedHost = null;
        allowConnection = false;
        pairingUntil = 0;
        if (profile != null && pending != null) {
            try { profile.disconnect(pending); } catch (SecurityException ignored) {}
        }
        this.listener.onIdle("Could not connect. Check that the board is nearby and ready for a Bluetooth keyboard.");
    }

    private final Runnable registrationTimeout = () -> fail(
            "This phone did not start Bluetooth keyboard mode. Turn Bluetooth off and on, then try again.");

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean active) {
            if (stopped) return;
            handler.removeCallbacks(registrationTimeout);
            registered = active;
            if (!active) {
                fail("Bluetooth keyboard mode ended. Open the app and try connecting again.");
                return;
            }
            listener.onReady();
        }

        @Override public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (stopped || device == null) return;
            if (state == BluetoothProfile.STATE_CONNECTED) {
                if (device.equals(host)) return;
                boolean selected = device.equals(requestedHost);
                boolean pairing = requestedHost == null && SystemClock.elapsedRealtime() < pairingUntil;
                if (!allowConnection || host != null || (!selected && !pairing)) {
                    try { if (profile != null) profile.disconnect(device); } catch (SecurityException ignored) {}
                    return;
                }
                handler.removeCallbacks(connectionTimeout);
                requestedHost = null;
                pairingUntil = 0;
                allowConnection = false;
                host = device;
                clearReports();
                try {
                    String name = device.getName();
                    listener.onConnected(name == null || name.isBlank() ? device.getAddress() : name);
                } catch (SecurityException e) {
                    fail("Nearby devices permission is required.");
                }
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && device.equals(host)) {
                clearReports();
                host = null;
                listener.onIdle("Bluetooth disconnected. Reconnect, then tap the board field again.");
            }
        }

        @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
            if (!registered || profile == null || !allowedPeer(device)) return;
            try {
                if (id == 0 && type == BluetoothHidDevice.REPORT_TYPE_INPUT) {
                    profile.replyReport(device, type, id, lastReport);
                } else if (id == 0 && type == BluetoothHidDevice.REPORT_TYPE_OUTPUT) {
                    profile.replyReport(device, type, id, new byte[] {(byte) (capsLock ? 2 : 0)});
                } else {
                    profile.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
                }
            } catch (SecurityException ignored) {}
        }

        @Override public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
            if (!registered || profile == null || !allowedPeer(device)) return;
            try {
                if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && id == 0 && data != null && data.length == 1) {
                    capsLock = (data[0] & 2) != 0;
                    profile.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS);
                } else {
                    profile.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_PARAM);
                }
            } catch (SecurityException ignored) {}
        }

        @Override public void onInterruptData(BluetoothDevice device, byte id, byte[] data) {
            if (id == 0 && allowedPeer(device) && data != null && data.length == 1) {
                capsLock = (data[0] & 2) != 0;
            }
        }

        @Override public void onVirtualCableUnplug(BluetoothDevice device) {
            if (!stopped && device != null && device.equals(host)) {
                clearReports();
                host = null;
                listener.onIdle("The board ended the pairing. Pair again from the board's Bluetooth settings.");
            }
        }
    };

    private boolean allowedPeer(BluetoothDevice device) {
        if (stopped || device == null) return false;
        if (host != null) return device.equals(host);
        if (!allowConnection) return false;
        return device.equals(requestedHost)
                || (requestedHost == null && SystemClock.elapsedRealtime() < pairingUntil);
    }

    private final BluetoothProfile.ServiceListener service = new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int id, BluetoothProfile proxy) {
            handler.post(() -> {
                if (!(proxy instanceof BluetoothHidDevice)) return;
                if (stopped) {
                    adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy);
                    return;
                }
                profile = (BluetoothHidDevice) proxy;
                BluetoothHidDeviceAppSdpSettings details = new BluetoothHidDeviceAppSdpSettings(
                        "Vecentrol Board", "Bluetooth keyboard", "Vecentrol Board",
                        BluetoothHidDevice.SUBCLASS1_KEYBOARD, KeyboardReports.DESCRIPTOR);
                try {
                    if (!profile.registerApp(details, null, null, handler::post, callback)) {
                        fail("Bluetooth keyboard mode could not start. Check the phone's Bluetooth settings.");
                    }
                } catch (SecurityException e) {
                    fail("Nearby devices permission is required.");
                }
            });
        }

        @Override public void onServiceDisconnected(int id) {
            handler.post(() -> {
                if (!stopped) fail("Bluetooth is unavailable. Turn it on and reconnect.");
            });
        }
    };

    void start() {
        try {
            if (adapter == null || !adapter.getProfileProxy(context, service, BluetoothProfile.HID_DEVICE)) {
                fail("Bluetooth keyboard mode is unavailable on this phone.");
                return;
            }
            handler.postDelayed(registrationTimeout, 9000);
        } catch (SecurityException e) {
            fail("Nearby devices permission is required.");
        }
    }

    boolean isReady() { return registered && !stopped; }

    void beginPairing(int seconds) {
        allowConnection = true;
        requestedHost = null;
        pairingUntil = SystemClock.elapsedRealtime() + seconds * 1000L;
        handler.removeCallbacks(connectionTimeout);
    }

    void endPairing() {
        allowConnection = false;
        pairingUntil = 0;
    }

    List<BluetoothDevice> pairedDevices() {
        if (!isReady()) return new ArrayList<>();
        try {
            return new ArrayList<>(adapter.getBondedDevices());
        } catch (SecurityException e) {
            fail("Nearby devices permission is required.");
            return new ArrayList<>();
        }
    }

    void connect(BluetoothDevice device) {
        if (!isReady() || host != null) return;
        endPairing();
        allowConnection = true;
        requestedHost = device;
        handler.removeCallbacks(connectionTimeout);
        try {
            if (profile.connect(device)) {
                handler.postDelayed(connectionTimeout, 15000);
                return;
            }
            if (profile.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED) {
                callback.onConnectionStateChanged(device, BluetoothProfile.STATE_CONNECTED);
                return;
            }
        } catch (SecurityException e) {
            fail("Nearby devices permission is required.");
            return;
        }
        connectionTimeout.run();
    }

    boolean enqueue(List<byte[]> keys) {
        if (host == null || !isReady()) return false;
        if (keys.size() > (MAX_QUEUED_REPORTS - reports.size()) / 2) {
            listener.onInputError("That text is too long to send at once. Type a shorter section.");
            return false;
        }
        for (byte[] key : keys) {
            reports.addLast(key);
            reports.addLast(KeyboardReports.RELEASED);
        }
        if (!pumping && !reports.isEmpty()) {
            pumping = true;
            handler.post(pump);
        }
        return true;
    }

    private final Runnable pump = new Runnable() {
        @Override public void run() {
            byte[] report = reports.pollFirst();
            if (stopped || profile == null || host == null || report == null) {
                pumping = false;
                return;
            }
            int usage = report[2] & 0xff;
            if (capsLock && usage >= 4 && usage <= 29) {
                report = report.clone();
                report[0] ^= 2;
            }
            try {
                if (profile.sendReport(host, 0, report)) {
                    lastReport = report;
                    handler.postDelayed(this, KEY_INTERVAL_MS);
                    return;
                }
            } catch (SecurityException ignored) {}
            stop();
            listener.onProblem("Typing stopped because the Bluetooth link could not send a key. Reconnect and check the board's text.");
        }
    };

    private void clearReports() {
        handler.removeCallbacks(pump);
        reports.clear();
        pumping = false;
        capsLock = false;
        lastReport = KeyboardReports.RELEASED;
    }

    void stop() {
        if (stopped) return;
        stopped = true;
        handler.removeCallbacksAndMessages(null);
        clearReports();
        if (profile == null) return;
        try {
            if (host != null) {
                profile.sendReport(host, 0, KeyboardReports.RELEASED);
                profile.disconnect(host);
            } else if (requestedHost != null) {
                profile.disconnect(requestedHost);
            }
            profile.unregisterApp();
        } catch (SecurityException ignored) {
        } finally {
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, profile);
        }
    }

    private void fail(String message) {
        stop();
        listener.onProblem(message);
    }
}
