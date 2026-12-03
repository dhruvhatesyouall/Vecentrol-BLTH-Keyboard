package app.vecentrol.board;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

@SuppressLint("MissingPermission") // Controller initialization follows the permission check below.
public final class MainActivity extends Activity implements BoardHid.Listener {
    private static final int NEARBY = 1;
    private static final int ENABLE_BLUETOOTH = 2;
    private static final int DISCOVERABLE = 3;
    private static final int PAIR_TIMEOUT = 120;
    private static final String[] PERMISSIONS = {
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private enum Action { PAIR, SAVED }

    private static final int BACKGROUND = 0xfff4f6f2;
    private static final int INK = 0xff192c25;
    private static final int MUTED = 0xff495c53;
    private static final int GREEN = 0xff16584b;
    private static final int LINE = 0xffd3ded5;
    private static final int ERROR = 0xff9b382a;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BoardHid hid;
    private Action pendingAction;
    private boolean connected;
    private TextView status;
    private TextView detail;
    private Button pair;
    private Button saved;
    private Button disconnect;
    private Button enter;
    private Button backspace;
    private TypingPad pad;
    private final Runnable pairingTimeout = () -> {
        if (hid != null) hid.endPairing();
        if (!connected) onIdle("Pairing window ended. If the board paired already, try Paired devices.");
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        buildScreen();
        onIdle("Pair this phone from the smartboard or connected PC.");
    }

    private void start(Action action) {
        pendingAction = action;
        handler.removeCallbacks(pairingTimeout);
        if (!hasPermissions()) {
            requestPermissions(PERMISSIONS, NEARBY);
            return;
        }
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            onProblem("This phone does not have an available Bluetooth adapter.");
            return;
        }
        if (!adapter.isEnabled()) {
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BLUETOOTH);
            } catch (ActivityNotFoundException | SecurityException e) {
                onProblem("Turn on Bluetooth in the phone settings, then try again.");
            }
            return;
        }
        if (hid != null && hid.isReady()) {
            onReady();
            return;
        }
        if (hid != null) hid.stop();
        setStatus("Starting Bluetooth", "Preparing this phone as a wireless keyboard.", false);
        setConnectButtons(false);
        hid = new BoardHid(this, this);
        hid.start();
    }

    private boolean hasPermissions() {
        for (String permission : PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != NEARBY || pendingAction == null) return;
        if (hasPermissions()) {
            start(pendingAction);
        } else {
            onProblem("Allow Nearby devices for Vecentrol Board in Android app settings, then retry.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == ENABLE_BLUETOOTH && pendingAction != null) {
            if (result == RESULT_OK) start(pendingAction);
            else onIdle("Turn on Bluetooth to connect.");
        }
        if (request == DISCOVERABLE && !connected) {
            if (result > 0 && hid != null && hid.isReady()) {
                hid.beginPairing(result);
                handler.postDelayed(pairingTimeout, result * 1000L);
            } else {
                if (hid != null) hid.endPairing();
                onIdle("Pairing was cancelled. Tap Pair new board to try again.");
            }
        }
    }

    @Override public void onReady() {
        Action action = pendingAction;
        pendingAction = null;
        setConnectButtons(true);
        if (action == Action.PAIR) showPairing();
        if (action == Action.SAVED) showPairedDevices();
    }

    private void showPairing() {
        hid.beginPairing(PAIR_TIMEOUT);
        String phone = hid.adapter.getName();
        if (phone == null || phone.isBlank()) phone = "this phone";
        setStatus("Ready to pair", "On the board, open Bluetooth settings and select " + phone + ".", false);
        Intent request = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, PAIR_TIMEOUT);
        try {
            startActivityForResult(request, DISCOVERABLE);
        } catch (ActivityNotFoundException | SecurityException e) {
            hid.endPairing();
            onProblem("Could not make the phone discoverable. Check Nearby devices permission.");
        }
    }

    private void showPairedDevices() {
        hid.endPairing();
        List<BluetoothDevice> devices = hid.pairedDevices();
        if (hid == null) return;
        if (devices.isEmpty()) {
            onIdle("No paired devices yet. Tap Pair new board to start.");
            return;
        }
        devices.sort((first, second) -> deviceName(first).compareToIgnoreCase(deviceName(second)));
        String[] names = new String[devices.size()];
        for (int i = 0; i < names.length; i++) names[i] = deviceName(devices.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Select your board or PC")
                .setItems(names, (dialog, index) -> {
                    if (hid == null || !hid.isReady() || connected) return;
                    setStatus("Connecting", "Connecting to " + names[index] + "…", false);
                    setConnectButtons(false);
                    disconnect.setVisibility(View.VISIBLE);
                    disconnect.setText("Cancel");
                    hid.connect(devices.get(index));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String deviceName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.isBlank() ? device.getAddress() : name;
        } catch (SecurityException e) {
            return "Bluetooth device";
        }
    }

    @Override public void onConnected(String name) {
        handler.removeCallbacks(pairingTimeout);
        connected = true;
        setStatus("Connected to " + name, "Tap a field on the board, then type here. Tap another field on the board to switch.", false);
        setConnectButtons(true);
        disconnect.setText("Disconnect");
        disconnect.setVisibility(View.VISIBLE);
        pad.setEnabled(true);
        pad.setHint("Tap here to open your keyboard");
        enter.setEnabled(true);
        backspace.setEnabled(true);
        pad.clearPending();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void onIdle(String message) {
        resetScreen(message, false);
    }

    @Override public void onProblem(String message) {
        if (hid != null) hid.stop();
        hid = null;
        resetScreen(message, true);
    }

    @Override public void onInputError(String message) {
        if (connected) detail.setText(message);
    }

    private void resetScreen(String message, boolean error) {
        pendingAction = null;
        connected = false;
        handler.removeCallbacks(pairingTimeout);
        pad.clearPending();
        pad.clearFocus();
        pad.setEnabled(false);
        pad.setHint("Connect a board to start typing");
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(pad.getWindowToken(), 0);
        enter.setEnabled(false);
        backspace.setEnabled(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        disconnect.setVisibility(View.GONE);
        setConnectButtons(true);
        setStatus(error ? "Connection unavailable" : "Not connected", message, error);
    }

    private void disconnect() {
        if (hid != null) hid.stop();
        hid = null;
        onIdle("Disconnected. Reconnect from Paired devices when you're ready.");
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (hid != null) hid.stop();
        super.onDestroy();
    }

    private void setStatus(String title, String message, boolean error) {
        status.setText(title);
        status.setTextColor(error ? ERROR : GREEN);
        detail.setText(message);
    }

    private void setConnectButtons(boolean enabled) {
        int visibility = connected ? View.GONE : View.VISIBLE;
        pair.setVisibility(visibility);
        saved.setVisibility(visibility);
        pair.setEnabled(enabled);
        saved.setEnabled(enabled);
    }

    private boolean sendText(String value) {
        if (!connected || hid == null) return false;
        List<byte[]> reports = KeyboardReports.encode(value.replace("\r\n", "\n").replace('\r', '\n'));
        if (reports == null) {
            onInputError("Use English (US) letters, numbers and punctuation. Emoji and other characters are unsupported.");
            return false;
        }
        return hid.enqueue(reports);
    }

    private boolean sendKey(int usage, int count) {
        if (!connected || hid == null || count < 0 || count > 128) return false;
        List<byte[]> keys = new ArrayList<>();
        for (int i = 0; i < count; i++) keys.add(KeyboardReports.press(usage, false));
        return hid.enqueue(keys);
    }

    private boolean sendKeyEvent(KeyEvent event) {
        int usage = switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyboardReports.ENTER;
            case KeyEvent.KEYCODE_DEL -> KeyboardReports.BACKSPACE;
            case KeyEvent.KEYCODE_FORWARD_DEL -> 0x4c;
            case KeyEvent.KEYCODE_TAB -> KeyboardReports.TAB;
            default -> 0;
        };
        if (usage != 0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (usage == KeyboardReports.ENTER) pad.flushPending();
                sendKey(usage, 1);
            }
            return true;
        }
        int codePoint = event.getUnicodeChar();
        if (codePoint <= 0 || !Character.isValidCodePoint(codePoint) || Character.isISOControl(codePoint)) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) sendText(new String(Character.toChars(codePoint)));
        return true;
    }

    private final class TypingPad extends EditText {
        private String pending = "";
        private int generation;

        TypingPad() { super(MainActivity.this); }

        void clearPending() {
            pending = "";
            generation++;
        }

        void flushPending() {
            String text = pending;
            pending = "";
            if (!text.isEmpty()) sendText(text);
        }

        @Override public InputConnection onCreateInputConnection(EditorInfo info) {
            if (!connected) return null;
            clearPending();
            int session = generation;
            info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            info.imeOptions = EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            info.actionLabel = "Enter";
            info.actionId = EditorInfo.IME_ACTION_GO;
            info.initialSelStart = 0;
            info.initialSelEnd = 0;
            return new BaseInputConnection(this, true) {
                private boolean active() { return connected && generation == session; }

                @Override public boolean commitText(CharSequence value, int newCursorPosition) {
                    if (!active()) return false;
                    pending = "";
                    return value != null && sendText(value.toString());
                }

                @Override public boolean setComposingText(CharSequence value, int newCursorPosition) {
                    if (!active()) return false;
                    pending = value == null ? "" : value.toString();
                    return true;
                }

                @Override public boolean finishComposingText() {
                    if (!active()) return false;
                    flushPending();
                    return true;
                }

                @Override public boolean deleteSurroundingText(int before, int after) {
                    if (!active()) return false;
                    boolean ok = before == 0 || sendKey(KeyboardReports.BACKSPACE, before);
                    return (after == 0 || sendKey(0x4c, after)) && ok;
                }

                @Override public boolean deleteSurroundingTextInCodePoints(int before, int after) {
                    return deleteSurroundingText(before, after);
                }

                @Override public boolean performEditorAction(int action) {
                    if (!active()) return false;
                    flushPending();
                    return sendKey(KeyboardReports.ENTER, 1);
                }

                @Override public boolean sendKeyEvent(KeyEvent event) {
                    return active() && MainActivity.this.sendKeyEvent(event);
                }
            };
        }

        @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
            return (connected && MainActivity.this.sendKeyEvent(event)) || super.onKeyDown(keyCode, event);
        }

        @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
            return (connected && MainActivity.this.sendKeyEvent(event)) || super.onKeyUp(keyCode, event);
        }
    }

    private void buildScreen() {
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });

        LinearLayout content = new LinearLayout(this);
        content.setFocusableInTouchMode(true);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(20), dp(20), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        setContentView(scroll);

        add(content, label("Vecentrol Board", 30, INK, true), 0);
        add(content, label("Bluetooth keyboard for your smartboard", 15, MUTED, false), 4);

        LinearLayout connection = card();
        add(content, connection, 20);
        status = label("", 18, GREEN, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(connection, status, 0);
        detail = label("", 14, MUTED, false);
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(connection, detail, 6);
        pair = button("Pair new board", true, v -> start(Action.PAIR));
        add(connection, pair, 14);
        saved = button("Paired devices", false, v -> start(Action.SAVED));
        add(connection, saved, 8);
        disconnect = button("Disconnect", false, v -> disconnect());
        add(connection, disconnect, 12);

        LinearLayout keyboard = card();
        add(content, keyboard, 12);
        add(keyboard, label("Live typing", 18, INK, true), 0);
        pad = new TypingPad();
        pad.setSingleLine();
        pad.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        pad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        pad.setTextColor(INK);
        pad.setHintTextColor(MUTED);
        pad.setPadding(dp(14), dp(12), dp(14), dp(12));
        pad.setMinHeight(dp(54));
        pad.setBackground(shape(0xfff6f8f5, LINE, 10));
        pad.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pad.setLongClickable(false);
        add(keyboard, pad, 10);
        enter = button("Enter", true, v -> {
            pad.flushPending();
            sendKey(KeyboardReports.ENTER, 1);
        });
        backspace = button("Backspace", false, v -> sendKey(KeyboardReports.BACKSPACE, 1));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1);
        first.setMarginEnd(dp(8));
        row.addView(enter, first);
        row.addView(backspace, new LinearLayout.LayoutParams(0, -2, 1));
        add(keyboard, row, 10);
        add(keyboard, label("Set the board’s physical keyboard layout to English (US).", 13, MUTED, false), 10);
        content.requestFocus();
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(shape(Color.WHITE, LINE, 16));
        return card;
    }

    private GradientDrawable shape(int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String text, boolean primary, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{0xff626d65, primary ? Color.WHITE : GREEN}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3316584b),
                shape(primary ? GREEN : 0xffedf4ef, 0, 10), null));
        button.setBackgroundTintList(new ColorStateList(states, new int[]{0xffe5ebe5, primary ? GREEN : 0xffedf4ef}));
        button.setOnClickListener(click);
        return button;
    }

    private void add(LinearLayout parent, View child, int marginTop) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(marginTop);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
