package com.moustafa.finder;

import android.Manifest;
import android.app.Activity;
import android.widget.ImageView;
import android.widget.GridView;
import android.os.ParcelUuid;
import android.graphics.drawable.GradientDrawable;
import android.content.DialogInterface;
import android.app.AlertDialog;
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
import android.graphics.Typeface;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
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
import java.util.LinkedHashMap;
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
        DeviceType type = DeviceType.UNKNOWN;
        boolean paired;
        String services = "";
        int appearance = -1;
        int deviceClass;
        double rssi;
        long seen;
    }

    private final Map<String, Device> devices = new LinkedHashMap<>();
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
    private RadarView radar;
    private ImageView findIcon;
    private Device selected;
    private AlertDialog card;
    private TextView cardText;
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
            if (record != null) {
                int appearance = appearance(record.getBytes());
                if (appearance >= 0) d.appearance = appearance;
                if (record.getServiceUuids() != null) {
                    StringBuilder list = new StringBuilder();
                    for (ParcelUuid uuid : record.getServiceUuids()) {
                        list.append(uuid.toString()).append(' ');
                    }
                    d.services = list.toString();
                }
            }
            try {
                if (bt.getBluetoothClass() != null) {
                    d.deviceClass = bt.getBluetoothClass().getDeviceClass();
                }
                d.paired = bt.getBondState() == BluetoothDevice.BOND_BONDED;
            } catch (SecurityException ignored) {
                // optional details, need the connect permission
            }
            DeviceType guess = DeviceType.guess(d.name, d.appearance, d.deviceClass, d.services);
            if (guess != DeviceType.UNKNOWN) d.type = guess;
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

    /** Reads the "appearance" field (type 0x19) from the raw advertisement, or -1. */
    private static int appearance(byte[] data) {
        if (data == null) return -1;
        int i = 0;
        while (i < data.length) {
            int length = data[i] & 0xFF;
            if (length == 0 || i + length >= data.length) break;
            if ((data[i + 1] & 0xFF) == 0x19 && length >= 3) {
                return (data[i + 2] & 0xFF) | ((data[i + 3] & 0xFF) << 8);
            }
            i += length + 1;
        }
        return -1;
    }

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
        int pad = dp(14);
        screen.setPadding(pad, pad, pad, pad);

        TextView header = text("رادار البلوتوث", 26);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        screen.addView(header);
        status = text("", 14);
        status.setTextColor(0xFF9AA6BA);
        status.setPadding(0, dp(6), 0, dp(12));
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

        GridView grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View reuse, ViewGroup parent) {
                LinearLayout cell = reuse == null ? newCell() : (LinearLayout) reuse;
                Device d = shown.get(i);
                int percent = Signal.percent(d.rssi);
                ((TextView) cell.getChildAt(0)).setText(title(d));
                ImageView icon = (ImageView) cell.getChildAt(1);
                icon.setImageResource(iconOf(d.type));
                icon.setBackground(circle(Signal.color(percent)));
                ((TextView) cell.getChildAt(2)).setText(percent + "%");
                return cell;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                showCard(shown.get(position));
            }
        });
        screen.addView(grid, new LinearLayout.LayoutParams(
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

    /** One device in the grid: name, round icon, closeness. */
    private LinearLayout newCell() {
        LinearLayout cell = column();
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(6), dp(10), dp(6), dp(10));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF1B2436);
        background.setCornerRadius(dp(16));
        cell.setBackground(background);

        TextView name = text("", 13);
        name.setLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(name);
        ImageView icon = new ImageView(this);
        int inner = dp(14);
        icon.setPadding(inner, inner, inner, inner);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(68), dp(68));
        size.setMargins(0, dp(6), 0, dp(6));
        cell.addView(icon, size);
        TextView percent = text("", 14);
        percent.setTextColor(0xFF9AA6BA);
        cell.addView(percent);
        return cell;
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    private static int iconOf(DeviceType type) {
        switch (type) {
            case WATCH: return R.drawable.type_watch;
            case PHONE: return R.drawable.type_phone;
            case COMPUTER: return R.drawable.type_computer;
            case AUDIO: return R.drawable.type_audio;
            case TV: return R.drawable.type_tv;
            case INPUT: return R.drawable.type_input;
            default: return R.drawable.type_unknown;
        }
    }

    /** Details of one device, kept up to date while open. */
    private void showCard(Device d) {
        selected = d;
        cardText = text("", 16);
        cardText.setGravity(Gravity.START);
        cardText.setPadding(dp(24), dp(8), dp(24), 0);
        updateCard();
        card = new AlertDialog.Builder(this)
                .setIcon(iconOf(d.type))
                .setTitle(title(d))
                .setView(cardText)
                .setPositiveButton("افتح الرادار", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openFinder(selected);
                    }
                })
                .setNegativeButton("إغلاق", null)
                .show();
    }

    private void updateCard() {
        if (selected == null || cardText == null) return;
        int percent = Signal.percent(selected.rssi);
        boolean lost = SystemClock.elapsedRealtime() - selected.seen > LOST_AFTER_MS;
        cardText.setText("النوع: " + selected.type.label
                + "\nالشركة: " + (selected.maker.isEmpty() ? "غير معروفة" : selected.maker)
                + "\nالعنوان: " + selected.address
                + "\nمقترن بالموبايل: " + (selected.paired ? "أيوه" : "لأ")
                + "\nالقرب: " + (lost ? "الإشارة راحت"
                        : percent + " من 100 (" + Signal.label(percent) + ")")
                + "\nقوة الإشارة: " + Math.round(selected.rssi) + " dBm");
    }

    private LinearLayout buildFindScreen() {
        LinearLayout screen = column();
        int pad = dp(16);
        screen.setPadding(pad, pad, pad, pad);
        screen.setGravity(Gravity.CENTER_HORIZONTAL);

        detail = text("", 20);
        screen.addView(detail);
        findIcon = new ImageView(this);
        screen.addView(findIcon, new LinearLayout.LayoutParams(dp(56), dp(56)));
        radar = new RadarView(this);
        screen.addView(radar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        heatLabel = text("", 32);
        heatLabel.setTypeface(Typeface.DEFAULT_BOLD);
        heatLabel.setPadding(0, 0, 0, dp(12));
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
        screen.addView(button("رجوع للأجهزة", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeFinder();
            }
        }));
        return screen;
    }

    private void openFinder(Device d) {
        target = d;
        findIcon.setImageResource(iconOf(d.type));
        refreshFinder();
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
        boolean lost = SystemClock.elapsedRealtime() - target.seen > LOST_AFTER_MS;
        int percent = Signal.percent(target.rssi);
        radar.show(percent, lost);
        radar.invalidate();
        heatLabel.setText(lost ? "الإشارة راحت" : Signal.label(percent));
        heatLabel.setTextColor(lost ? 0xFF9AA6BA : Signal.color(percent));
        detail.setText(lost ? title(target)
                : title(target) + "\n" + Math.round(target.rssi) + " dBm");
    }

    private void refreshList() {
        long now = SystemClock.elapsedRealtime();
        shown.clear();
        for (Device d : devices.values()) {
            if (now - d.seen < FORGET_AFTER_MS) shown.add(d);
        }
        // stable order (first seen), named devices first, so icons do not jump while tapping
        Collections.sort(shown, new Comparator<Device>() {
            @Override
            public int compare(Device a, Device b) {
                return Boolean.compare(a.name == null, b.name == null);
            }
        });
        adapter.notifyDataSetChanged();
        updateCard();
        if (scanner != null) {
            status.setText("بدوّر… لقيت " + shown.size() + " جهاز. دوس على أي جهاز.");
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
        return d.maker.isEmpty() ? d.type.label : d.type.label + " " + d.maker;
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
