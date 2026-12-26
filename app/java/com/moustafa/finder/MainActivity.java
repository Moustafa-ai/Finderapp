package com.moustafa.finder;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int BACKGROUND = 0xFF101828;
    private static final long LOST_AFTER_MS = 6000;
    private static final long FORGET_AFTER_MS = 30000;

    private static final class Device {
        String address;
        String name;
        String maker = "";
        double rssi;
        long seen;
    }

    private final Map<String, Device> devices = new HashMap<>();
    private final List<Device> shown = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private BluetoothLeScanner scanner;
    private Device target;
    private Updater updater;
    private ToneGenerator tone;
    private boolean soundOn = true;
    private boolean askedPermission;
    private boolean scanFailed;

    private LinearLayout listScreen;
    private LinearLayout findScreen;
    private TextView status;
    private TextView bigNumber;
    private TextView heatLabel;
    private TextView detail;
    private BaseAdapter adapter;

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult result) {
            BluetoothDevice bt = result.getDevice();
            Device d = devices.get(bt.getAddress());
            if (d == null) {
                d = new Device();
                d.address = bt.getAddress();
                d.rssi = result.getRssi();
                devices.put(d.address, d);
            } else {
                d.rssi = Signal.smooth(d.rssi, result.getRssi());
            }
            d.seen = SystemClock.elapsedRealtime();
            ScanRecord record = result.getScanRecord();
            String name = record == null ? null : record.getDeviceName();
            if (name == null) {
                try {
                    name = bt.getName();
                } catch (SecurityException ignored) {
                    // no name without the connect permission
                }
            }
            if (name != null && !name.trim().isEmpty()) d.name = name.trim();
            if (record != null && record.getManufacturerSpecificData() != null
                    && record.getManufacturerSpecificData().size() > 0) {
                d.maker = maker(record.getManufacturerSpecificData().keyAt(0));
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanner = null;
            scanFailed = true;
            status.setText("البحث فشل (كود " + errorCode + "). اقفل البلوتوث وافتحه تاني.");
        }
    };

    /** Bluetooth SIG company identifiers for the most common makers. */
    private static String maker(int id) {
        switch (id) {
            case 0x004C: return "Apple";
            case 0x0075: return "Samsung";
            case 0x0006: return "Microsoft";
            case 0x00E0: return "Google";
            case 0x038F: return "Xiaomi";
            case 0x027D: return "Huawei";
            default: return "";
        }
    }

    private final Runnable listTick = new Runnable() {
        @Override
        public void run() {
            watchBluetooth();
            refreshList();
            handler.postDelayed(this, 1500);
        }
    };

    private final Runnable findTick = new Runnable() {
        @Override
        public void run() {
            watchBluetooth();
            refreshFinder();
            handler.postDelayed(this, 250);
        }
    };

    private final Runnable beep = new Runnable() {
        @Override
        public void run() {
            long wait = 500;
            if (target != null && SystemClock.elapsedRealtime() - target.seen < LOST_AFTER_MS) {
                if (soundOn && tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 60);
                wait = Signal.beepInterval(Signal.percent(target.rssi));
            }
            handler.postDelayed(this, wait);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updater = new Updater(this);
        LinearLayout root = column();
        root.setBackgroundColor(BACKGROUND);
        listScreen = buildListScreen();
        findScreen = buildFindScreen();
        findScreen.setVisibility(View.GONE);
        root.addView(listScreen, fill());
        root.addView(findScreen, fill());
        setContentView(root);
    }

    private LinearLayout buildListScreen() {
        LinearLayout screen = column();
        int pad = dp(16);
        screen.setPadding(pad, pad, pad, pad);

        screen.addView(text("رادار البلوتوث", 26));
        status = text("", 15);
        status.setTextColor(0xFFB9C2D0);
        status.setPadding(0, dp(8), 0, dp(8));
        status.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askedPermission = false;
                scanFailed = false;
                if (Build.VERSION.SDK_INT < 31 && !locationOn()) {
                    startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    return;
                }
                stopScan();
                startScan();
            }
        });
        screen.addView(status);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View reuse, ViewGroup parent) {
                TextView row = reuse instanceof TextView ? (TextView) reuse : text("", 16);
                Device d = shown.get(i);
                int percent = Signal.percent(d.rssi);
                row.setText(title(d) + "\n" + percent + "%   " + d.address);
                row.setTextColor(Color.WHITE);
                row.setBackgroundColor(Signal.color(percent));
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                openFinder(shown.get(position));
            }
        });
        screen.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        screen.addView(button("تحديث التطبيق (نسختك " + Updater.installedVersion(this) + ")",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        updater.check();
                    }
                }));
        return screen;
    }

    private LinearLayout buildFindScreen() {
        LinearLayout screen = column();
        int pad = dp(16);
        screen.setPadding(pad, pad, pad, pad);
        screen.setGravity(Gravity.CENTER_HORIZONTAL);

        detail = text("", 18);
        screen.addView(detail);
        bigNumber = text("", 110);
        screen.addView(bigNumber, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        heatLabel = text("", 34);
        screen.addView(heatLabel);

        final Button sound = button("الصوت: شغال", null);
        sound.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                soundOn = !soundOn;
                sound.setText(soundOn ? "الصوت: شغال" : "الصوت: مقفول");
            }
        });
        screen.addView(sound);
        screen.addView(button("رجوع للقائمة", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeFinder();
            }
        }));
        return screen;
    }

    private void openFinder(Device d) {
        target = d;
        listScreen.setVisibility(View.GONE);
        findScreen.setVisibility(View.VISIBLE);
        handler.removeCallbacks(listTick);
        handler.post(findTick);
        handler.post(beep);
    }

    private void closeFinder() {
        target = null;
        handler.removeCallbacks(findTick);
        handler.removeCallbacks(beep);
        findScreen.setBackgroundColor(BACKGROUND);
        findScreen.setVisibility(View.GONE);
        listScreen.setVisibility(View.VISIBLE);
        handler.post(listTick);
    }

    @Override
    public void onBackPressed() {
        if (target != null) closeFinder();
        else super.onBackPressed();
    }

    private void refreshFinder() {
        if (target == null) return;
        if (SystemClock.elapsedRealtime() - target.seen > LOST_AFTER_MS) {
            findScreen.setBackgroundColor(0xFF4B5563);
            bigNumber.setText("؟");
            heatLabel.setText("الإشارة راحت");
            detail.setText(title(target));
            return;
        }
        int percent = Signal.percent(target.rssi);
        findScreen.setBackgroundColor(Signal.color(percent));
        bigNumber.setText(String.valueOf(percent));
        heatLabel.setText(Signal.label(percent));
        detail.setText(title(target) + "\n" + Math.round(target.rssi) + " dBm");
    }

    private void refreshList() {
        long now = SystemClock.elapsedRealtime();
        shown.clear();
        for (Device d : devices.values()) {
            if (now - d.seen < FORGET_AFTER_MS) shown.add(d);
        }
        Collections.sort(shown, new Comparator<Device>() {
            @Override
            public int compare(Device a, Device b) {
                if ((a.name == null) != (b.name == null)) return a.name == null ? 1 : -1;
                return Double.compare(b.rssi, a.rssi);
            }
        });
        adapter.notifyDataSetChanged();
        if (scanner != null) {
            status.setText("بدوّر… لقيت " + shown.size() + " جهاز. دوس على اللي عايز تلاقيه.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        tone = createTone();
        startScan();
        if (target != null) {
            handler.post(findTick);
            handler.post(beep);
        } else {
            handler.post(listTick);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
        stopScan();
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }

    private static ToneGenerator createTone() {
        try {
            return new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String[] permissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[] {
                    "android.permission.BLUETOOTH_SCAN",
                    "android.permission.BLUETOOTH_CONNECT",
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION};
        }
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private void startScan() {
        if (scanner != null) return;
        for (String p : permissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                status.setText("محتاج إذن البلوتوث والموقع (الدقيق). دوس هنا.");
                if (!askedPermission) {
                    askedPermission = true;
                    requestPermissions(permissions(), 1);
                } else {
                    // refused earlier and Android will not ask again
                    status.setText("محتاج إذن البلوتوث والموقع الدقيق من إعدادات التطبيق.");
                }
                return;
            }
        }
        askedPermission = true;
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter bt = manager == null ? null : manager.getAdapter();
        if (bt == null || !bt.isEnabled()) {
            status.setText("البلوتوث مقفول. افتحه ودوس هنا.");
            return;
        }
        if (Build.VERSION.SDK_INT < 31 && !locationOn()) {
            status.setText("افتح خدمة الموقع (GPS) ودوس هنا.");
            return;
        }
        scanner = bt.getBluetoothLeScanner();
        if (scanner == null) return;
        scanner.startScan(null, new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build(), callback);
        status.setText("بدوّر على الأجهزة…");
    }

    /** Stops and restarts the scan when the user toggles Bluetooth while the app is open. */
    private void watchBluetooth() {
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter bt = manager == null ? null : manager.getAdapter();
        boolean on = bt != null && bt.isEnabled();
        if (!on && scanner != null) {
            stopScan();
            status.setText("البلوتوث مقفول. افتحه ودوس هنا.");
        } else if (on && scanner == null && !scanFailed && askedPermission) {
            startScan();
        }
    }

    private boolean locationOn() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private void stopScan() {
        if (scanner == null) return;
        try {
            scanner.stopScan(callback);
        } catch (RuntimeException ignored) {
            // Bluetooth was switched off meanwhile
        }
        scanner = null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        // onResume runs again after the dialog and starts the scan
    }

    private static String title(Device d) {
        if (d.name != null) return d.name;
        return d.maker.isEmpty() ? "جهاز من غير اسم" : "جهاز " + d.maker + " من غير اسم";
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private Button button(String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
