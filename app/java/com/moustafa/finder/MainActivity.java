package com.moustafa.finder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int BACKGROUND = 0xFF0B1120;
    private static final int SURFACE = 0xFF151E32;
    private static final int SURFACE_ALT = 0xFF1E293B;
    private static final int TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int TEXT_MUTED = 0xFF94A3B8;
    private static final int ACCENT = 0xFF3B82F6;
    private static final int GOLD = 0xFFF59E0B;

    private static final long LOST_AFTER_MS = 6000;
    private static final long FORGET_AFTER_MS = 30000;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_FAV = 1;
    private static final int FILTER_NAMED = 2;
    private static final int FILTER_AUDIO = 3;
    private static final int FILTER_WATCH = 4;
    private static final int FILTER_PHONE = 5;
    private static final int FILTER_COMPUTER = 6;
    private static final int FILTER_TV = 7;
    private static final int FILTER_INPUT = 8;
    private static final int FILTER_HISTORY = 9;

    private static final class Device {
        String address;
        String name;
        String maker = "";
        DeviceType type = DeviceType.UNKNOWN;
        boolean paired;
        boolean classic;
        boolean offline;
        String services = "";
        int appearance = -1;
        int deviceClass;
        double rssi;
        long seen;
        long lastSeenEpochMs;
    }

    private final Map<String, Device> devices = new LinkedHashMap<>();
    private final Map<String, Long> lastAlertMs = new LinkedHashMap<>();
    private final List<Device> shown = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<TextView> filterChips = new ArrayList<>();
    private final DeviceHistory history = new DeviceHistory();

    private SharedPreferences prefs;
    private BluetoothLeScanner scanner;
    private boolean classicScanning;
    private boolean classicReceiverRegistered;
    private int historyTickCount;
    private Device target;
    private double lastTrendRssi;
    private boolean hasTrendBase;
    private Updater updater;
    private ToneGenerator tone;
    private Vibrator vibrator;
    private boolean soundOn = true;
    private boolean vibrateOn = true;
    private boolean sortBySignal = true;
    private int activeFilter = FILTER_ALL;
    private String searchQuery = "";
    private boolean askedPermission;
    private boolean scanFailed;

    private LinearLayout listScreen;
    private LinearLayout findScreen;
    private TextView status;
    private TextView emptyHint;
    private TextView sortChip;
    private TextView classicChip;
    private RadarView radar;
    private SignalGraphView graph;
    private ImageView findIcon;
    private Device selected;
    private AlertDialog card;
    private TextView cardStarBtn;
    private TextView cardWatchBtn;
    private TextView cardTitleView;
    private TextView cardTypeValue;
    private TextView cardMakerValue;
    private TextView cardAddrValue;
    private TextView cardPairValue;
    private TextView cardCloseValue;
    private TextView cardDistValue;
    private TextView cardRssiValue;
    private TextView heatLabel;
    private TextView trendPill;
    private TextView detail;
    private TextView detailSub;
    private BaseAdapter adapter;

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult result) {
            recordDevice(result.getDevice(), result.getRssi(), result.getScanRecord(), false);
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanner = null;
            scanFailed = true;
            status.setText("البحث فشل (كود " + errorCode + "). اقفل البلوتوث وافتحه تاني.");
        }
    };

    private final BroadcastReceiver classicReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice bt = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (bt != null) {
                    short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -78);
                    recordDevice(bt, rssi, null, true);
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                classicScanning = false;
                updateClassicChip();
            }
        }
    };

    private void recordDevice(BluetoothDevice bt, int rssi, ScanRecord record, boolean fromClassic) {
        if (bt == null || bt.getAddress() == null) return;
        long nowMono = SystemClock.elapsedRealtime();
        Device d = devices.get(bt.getAddress());
        boolean wasLost = d == null || (nowMono - d.seen > LOST_AFTER_MS);
        if (d == null) {
            d = new Device();
            d.address = bt.getAddress();
            d.rssi = rssi;
            devices.put(d.address, d);
        } else {
            d.rssi = Signal.smooth(d.rssi, rssi);
        }
        d.seen = nowMono;
        d.lastSeenEpochMs = System.currentTimeMillis();
        d.offline = false;
        if (fromClassic) d.classic = true;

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

        if (d.name != null || isFavorite(d.address) || isWatched(d.address)) {
            history.put(d.address, d.name, d.maker, d.type, d.lastSeenEpochMs, d.rssi);
        }
        if (isWatched(d.address) && (wasLost || Signal.percent(d.rssi) >= 65)) {
            notifyWatched(d);
        }
    }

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

    /** Bluetooth SIG company identifiers for common makers. */
    private static String maker(int id) {
        switch (id) {
            case 0x004C: return "Apple";
            case 0x0075: return "Samsung";
            case 0x0006: return "Microsoft";
            case 0x00E0: return "Google";
            case 0x038F: return "Xiaomi";
            case 0x027D: return "Huawei";
            case 0x012D: return "Sony";
            case 0x0057: return "Harman / JBL";
            case 0x009E: return "Bose";
            case 0x0087: return "Garmin";
            case 0x0067: return "GN / Jabra";
            case 0x00E7: return "Anker";
            case 0x079A: return "Oppo";
            case 0x0310: return "Lenovo";
            case 0x000D: return "Texas Instruments";
            case 0x0046: return "MediaTek";
            default: return "";
        }
    }

    private final Runnable listTick = new Runnable() {
        @Override
        public void run() {
            watchBluetooth();
            refreshList();
            historyTickCount++;
            if (historyTickCount % 8 == 0) history.save(prefs);
            handler.postDelayed(this, 1200);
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
                int percent = Signal.percent(target.rssi);
                if (soundOn && tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 55);
                if (vibrateOn && vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(percent >= 80 ? 45 : 25);
                }
                wait = Signal.beepInterval(percent);
            }
            handler.postDelayed(this, wait);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(BACKGROUND);
            getWindow().setNavigationBarColor(BACKGROUND);
        }
        prefs = getSharedPreferences("finder_prefs", MODE_PRIVATE);
        history.load(prefs);
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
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
        screen.setPadding(pad, dp(12), pad, dp(10));

        // Header row: title + compact update pill
        LinearLayout headerRow = row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = column();
        TextView header = text("رادار البلوتوث", 24);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setGravity(Gravity.START);
        titleCol.addView(header);

        status = text("جاري التجهيز…", 13);
        status.setTextColor(TEXT_MUTED);
        status.setGravity(Gravity.START);
        status.setPadding(0, dp(2), 0, 0);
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
        titleCol.addView(status);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView updateBtn = pill("تحديث v" + Updater.installedVersion(this), SURFACE_ALT, TEXT_PRIMARY, 12);
        updateBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                updater.check();
            }
        });
        headerRow.addView(updateBtn);
        screen.addView(headerRow);

        // Search box
        LinearLayout searchBar = row();
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(roundedRect(SURFACE, dp(12), 0x22FFFFFF, dp(1)));
        searchBar.setPadding(dp(12), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(0, dp(10), 0, dp(8));

        final EditText searchInput = new EditText(this);
        searchInput.setHint("ابحث بالاسم أو الشركة أو العنوان…");
        searchInput.setHintTextColor(TEXT_MUTED);
        searchInput.setTextColor(TEXT_PRIMARY);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setPadding(0, dp(6), 0, dp(6));

        final TextView clearBtn = text("✕", 14);
        clearBtn.setTextColor(TEXT_MUTED);
        clearBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchInput.setText("");
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s.toString().trim().toLowerCase(Locale.US);
                clearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                refreshList();
            }
        });

        searchBar.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        searchBar.addView(clearBtn);
        screen.addView(searchBar, searchLp);

        // Filter chips + Sort toggle
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = row();
        chipRow.setGravity(Gravity.CENTER_VERTICAL);

        sortChip = pill("ترتيب: الأقرب", SURFACE_ALT, ACCENT, 12);
        sortChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sortBySignal = !sortBySignal;
                sortChip.setText(sortBySignal ? "ترتيب: الأقرب" : "ترتيب: ثابت");
                sortChip.setTextColor(sortBySignal ? ACCENT : TEXT_MUTED);
                refreshList();
            }
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sortLp.setMargins(0, 0, dp(6), 0);
        chipRow.addView(sortChip, sortLp);

        classicChip = pill("كلاسيك", SURFACE_ALT, TEXT_MUTED, 12);
        classicChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleClassicScan();
            }
        });
        LinearLayout.LayoutParams classicLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        classicLp.setMargins(0, 0, dp(6), 0);
        chipRow.addView(classicChip, classicLp);

        addFilterChip(chipRow, "الكل", FILTER_ALL);
        addFilterChip(chipRow, "المفضلة ★", FILTER_FAV);
        addFilterChip(chipRow, "السجل", FILTER_HISTORY);
        addFilterChip(chipRow, "المسمّاة", FILTER_NAMED);
        addFilterChip(chipRow, "سماعات", FILTER_AUDIO);
        addFilterChip(chipRow, "ساعات", FILTER_WATCH);
        addFilterChip(chipRow, "موبايلات", FILTER_PHONE);
        addFilterChip(chipRow, "كمبيوتر", FILTER_COMPUTER);
        addFilterChip(chipRow, "شاشات", FILTER_TV);
        addFilterChip(chipRow, "ملحقات", FILTER_INPUT);
        updateFilterChips();

        scroll.addView(chipRow);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.setMargins(0, 0, 0, dp(10));
        screen.addView(scroll, scrollLp);

        // Empty hint
        emptyHint = text("مفيش أجهزة مطابقة للبحث أو الفلتر ده.", 14);
        emptyHint.setTextColor(TEXT_MUTED);
        emptyHint.setPadding(0, dp(24), 0, dp(12));
        emptyHint.setVisibility(View.GONE);
        screen.addView(emptyHint);

        // Devices grid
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
                int sigColor = d.offline ? TEXT_MUTED : Signal.color(percent);
                boolean fav = isFavorite(d.address);
                boolean watch = isWatched(d.address);

                cell.setBackground(roundedRect(SURFACE, dp(16),
                        fav ? (0x99000000 | (GOLD & 0x00FFFFFF)) : (0x33000000 | (sigColor & 0x00FFFFFF)),
                        dp(1)));

                LinearLayout topRow = (LinearLayout) cell.getChildAt(0);
                TextView star = (TextView) topRow.getChildAt(0);
                if (fav || watch) {
                    star.setVisibility(View.VISIBLE);
                    star.setText((fav ? "★" : "") + (watch ? "🔔" : ""));
                } else {
                    star.setVisibility(View.INVISIBLE);
                }
                TextView pctBadge = (TextView) topRow.getChildAt(1);
                pctBadge.setText(d.offline ? "بعيد" : percent + "%");
                pctBadge.setTextColor(sigColor);
                pctBadge.setBackground(roundedRect(0x22000000 | (sigColor & 0x00FFFFFF), dp(8), 0, 0));

                ImageView icon = (ImageView) cell.getChildAt(1);
                icon.setImageResource(iconOf(d.type));
                icon.setBackground(ringCircle(0x26000000 | (sigColor & 0x00FFFFFF), sigColor, dp(2)));

                TextView name = (TextView) cell.getChildAt(2);
                name.setText(title(d));

                TextView sub = (TextView) cell.getChildAt(3);
                if (d.offline) {
                    sub.setText(DeviceHistory.agoLabel(d.lastSeenEpochMs));
                } else {
                    sub.setText(d.maker.isEmpty() ? Signal.distanceLabel(d.rssi) : d.maker);
                }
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

        return screen;
    }

    private void addFilterChip(LinearLayout parent, String label, final int filterId) {
        TextView chip = pill(label, SURFACE, TEXT_MUTED, 12);
        chip.setTag(filterId);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeFilter = filterId;
                updateFilterChips();
                refreshList();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), 0);
        parent.addView(chip, lp);
        filterChips.add(chip);
    }

    private void updateFilterChips() {
        for (TextView chip : filterChips) {
            int id = (Integer) chip.getTag();
            boolean selectedChip = (id == activeFilter);
            chip.setBackground(roundedRect(selectedChip ? ACCENT : SURFACE_ALT, dp(16), 0, 0));
            chip.setTextColor(selectedChip ? Color.WHITE : TEXT_MUTED);
            chip.setTypeface(selectedChip ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    /** One device card in the grid: top badge row, round icon, name, subtitle. */
    private LinearLayout newCell() {
        LinearLayout cell = column();
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(8), dp(8), dp(8), dp(10));

        LinearLayout topRow = row();
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView star = text("★", 12);
        star.setTextColor(GOLD);
        topRow.addView(star, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        star.setGravity(Gravity.START);

        TextView pct = text("0%", 11);
        pct.setTypeface(Typeface.DEFAULT_BOLD);
        pct.setPadding(dp(6), dp(2), dp(6), dp(2));
        topRow.addView(pct);
        cell.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView icon = new ImageView(this);
        int inner = dp(13);
        icon.setPadding(inner, inner, inner, inner);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(58), dp(58));
        size.setMargins(0, dp(6), 0, dp(6));
        cell.addView(icon, size);

        TextView name = text("", 12);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(name);

        TextView sub = text("", 10);
        sub.setTextColor(TEXT_MUTED);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(2), 0, 0);
        cell.addView(sub);
        return cell;
    }

    private static GradientDrawable ringCircle(int fillColor, int strokeColor, int strokePx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fillColor);
        shape.setStroke(strokePx, strokeColor);
        return shape;
    }

    private static GradientDrawable roundedRect(int fillColor, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(radiusPx);
        shape.setColor(fillColor);
        if (strokePx > 0) shape.setStroke(strokePx, strokeColor);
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

    /** Custom dark-styled details dialog of one device, kept up to date while open. */
    private void showCard(Device d) {
        selected = d;
        LinearLayout box = column();
        box.setBackgroundColor(SURFACE);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));

        // Top header inside dialog
        LinearLayout top = row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        int inner = dp(10);
        icon.setPadding(inner, inner, inner, inner);
        icon.setImageResource(iconOf(d.type));
        icon.setBackground(ringCircle(0x263B82F6, ACCENT, dp(2)));
        top.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));

        cardTitleView = text(title(d), 18);
        cardTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        cardTitleView.setGravity(Gravity.START);
        cardTitleView.setPadding(dp(12), 0, dp(8), 0);
        top.addView(cardTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        cardStarBtn = pill("", SURFACE_ALT, GOLD, 16);
        cardStarBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selected == null) return;
                setFavorite(selected.address, !isFavorite(selected.address));
                updateCard();
                refreshList();
            }
        });
        top.addView(cardStarBtn);
        box.addView(top);

        // Quick action pills: Rename + Proximity Alert
        LinearLayout quickActions = row();
        LinearLayout.LayoutParams qaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qaLp.setMargins(0, dp(10), 0, dp(12));

        TextView renameBtn = pill("تغيير الاسم", SURFACE_ALT, TEXT_MUTED, 12);
        renameBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selected != null) promptRename(selected);
            }
        });
        LinearLayout.LayoutParams renLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        renLp.setMargins(0, 0, dp(8), 0);
        quickActions.addView(renameBtn, renLp);

        cardWatchBtn = pill("🔔 نبّهني لما يظهر", SURFACE_ALT, TEXT_MUTED, 12);
        cardWatchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selected == null) return;
                boolean next = !isWatched(selected.address);
                setWatched(selected.address, next);
                if (next) {
                    requestNotificationPermissionIfNeeded();
                    Toast.makeText(MainActivity.this,
                            "هيجيلك تنبيه أول ما الجهاز يظهر أو يقرب", Toast.LENGTH_SHORT).show();
                }
                updateCard();
                refreshList();
            }
        });
        quickActions.addView(cardWatchBtn);
        box.addView(quickActions, qaLp);

        // Info rows
        LinearLayout infoBox = column();
        infoBox.setBackground(roundedRect(BACKGROUND, dp(12), 0x22FFFFFF, dp(1)));
        infoBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        cardTypeValue = addInfoRow(infoBox, "النوع");
        cardMakerValue = addInfoRow(infoBox, "الشركة");
        cardAddrValue = addInfoRow(infoBox, "العنوان");
        cardPairValue = addInfoRow(infoBox, "الاقتران");
        cardCloseValue = addInfoRow(infoBox, "القرب");
        cardDistValue = addInfoRow(infoBox, "المسافة التقريبية");
        cardRssiValue = addInfoRow(infoBox, "قوة الإشارة");
        box.addView(infoBox);

        // Action buttons
        LinearLayout actions = row();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.setMargins(0, dp(14), 0, 0);

        TextView closeBtn = pill("إغلاق", SURFACE_ALT, TEXT_PRIMARY, 14);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (card != null) card.dismiss();
            }
        });

        TextView openBtn = pill("افتح الرادار", ACCENT, Color.WHITE, 14);
        openBtn.setTypeface(Typeface.DEFAULT_BOLD);
        openBtn.setGravity(Gravity.CENTER);
        openBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        openBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (card != null) card.dismiss();
                if (selected != null) openFinder(selected);
            }
        });

        LinearLayout.LayoutParams btnLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        btnLeft.setMargins(0, 0, dp(8), 0);
        actions.addView(openBtn, btnLeft);
        actions.addView(closeBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(actions, actLp);

        updateCard();
        card = new AlertDialog.Builder(this)
                .setView(box)
                .show();
    }

    private TextView addInfoRow(LinearLayout parent, String label) {
        LinearLayout r = row();
        r.setPadding(0, dp(4), 0, dp(4));
        TextView k = text(label, 13);
        k.setTextColor(TEXT_MUTED);
        k.setGravity(Gravity.START);
        TextView v = text("", 13);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.END);
        r.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        parent.addView(r);
        return v;
    }

    private void promptRename(final Device d) {
        final EditText input = new EditText(this);
        input.setText(nickname(d.address));
        input.setHint("اكتب اسم مخصص للجهاز (أو سيبه فاضي)");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("تسمية الجهاز")
                .setView(input)
                .setPositiveButton("حفظ", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        setNickname(d.address, input.getText().toString().trim());
                        updateCard();
                        refreshList();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void updateCard() {
        if (selected == null || cardTitleView == null) return;
        int percent = Signal.percent(selected.rssi);
        boolean lost = selected.offline || (SystemClock.elapsedRealtime() - selected.seen > LOST_AFTER_MS);
        boolean fav = isFavorite(selected.address);
        boolean watch = isWatched(selected.address);

        cardTitleView.setText(title(selected));
        cardStarBtn.setText(fav ? "★ مفضل" : "☆ تفضيل");
        cardStarBtn.setTextColor(fav ? GOLD : TEXT_MUTED);
        if (cardWatchBtn != null) {
            cardWatchBtn.setText(watch ? "🔔 التنبيه شغال" : "🔔 نبّهني لما يظهر");
            cardWatchBtn.setTextColor(watch ? Color.WHITE : TEXT_MUTED);
            cardWatchBtn.setBackground(roundedRect(watch ? ACCENT : SURFACE_ALT, dp(16), 0, 0));
        }
        cardTypeValue.setText(selected.type.label + (selected.classic ? " (Classic)" : ""));
        cardMakerValue.setText(selected.maker.isEmpty() ? "غير معروفة" : selected.maker);
        cardAddrValue.setText(selected.address);
        cardPairValue.setText(selected.paired ? "مقترن" : "غير مقترن");
        cardCloseValue.setText(lost
                ? (selected.lastSeenEpochMs > 0
                        ? "آخر ظهور " + DeviceHistory.agoLabel(selected.lastSeenEpochMs)
                        : "الإشارة راحت")
                : percent + "% (" + Signal.label(percent) + ")");
        cardCloseValue.setTextColor(lost ? TEXT_MUTED : Signal.color(percent));
        cardDistValue.setText(lost ? "—" : Signal.distanceLabel(selected.rssi));
        cardRssiValue.setText(Math.round(selected.rssi) + " dBm");
    }

    private LinearLayout buildFindScreen() {
        LinearLayout screen = column();
        int pad = dp(16);
        screen.setPadding(pad, dp(12), pad, pad);
        screen.setGravity(Gravity.CENTER_HORIZONTAL);

        // Top bar: Back pill + Device title + icon
        LinearLayout topBar = row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView backBtn = pill("← رجوع", SURFACE_ALT, TEXT_PRIMARY, 13);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeFinder();
            }
        });
        topBar.addView(backBtn);

        LinearLayout infoCol = column();
        infoCol.setPadding(dp(10), 0, dp(10), 0);
        detail = text("", 17);
        detail.setTypeface(Typeface.DEFAULT_BOLD);
        detailSub = text("", 12);
        detailSub.setTextColor(TEXT_MUTED);
        infoCol.addView(detail);
        infoCol.addView(detailSub);
        topBar.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        findIcon = new ImageView(this);
        int inner = dp(8);
        findIcon.setPadding(inner, inner, inner, inner);
        findIcon.setBackground(ringCircle(SURFACE, ACCENT, dp(1)));
        topBar.addView(findIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        screen.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Radar
        radar = new RadarView(this);
        screen.addView(radar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Heat label + trend pill
        LinearLayout statusRow = row();
        statusRow.setGravity(Gravity.CENTER);
        heatLabel = text("", 26);
        heatLabel.setTypeface(Typeface.DEFAULT_BOLD);
        statusRow.addView(heatLabel);

        trendPill = pill("ثابت •", SURFACE_ALT, TEXT_MUTED, 12);
        LinearLayout.LayoutParams trendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trendLp.setMargins(dp(10), 0, 0, 0);
        statusRow.addView(trendPill, trendLp);
        screen.addView(statusRow);

        // Live signal sparkline card
        LinearLayout graphCard = column();
        graphCard.setBackground(roundedRect(SURFACE, dp(12), 0x22FFFFFF, dp(1)));
        graphCard.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams graphCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        graphCardLp.setMargins(0, dp(8), 0, dp(12));
        graph = new SignalGraphView(this);
        graphCard.addView(graph, fill());
        screen.addView(graphCard, graphCardLp);

        // Bottom controls: Sound + Vibrate
        LinearLayout controls = row();
        final TextView soundBtn = pill("الصوت: شغال", SURFACE_ALT, TEXT_PRIMARY, 14);
        soundBtn.setGravity(Gravity.CENTER);
        soundBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        soundBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                soundOn = !soundOn;
                soundBtn.setText(soundOn ? "الصوت: شغال" : "الصوت: مقفول");
                soundBtn.setBackground(roundedRect(soundOn ? SURFACE_ALT : SURFACE, dp(12),
                        soundOn ? ACCENT : 0x22FFFFFF, dp(1)));
            }
        });
        soundBtn.setBackground(roundedRect(SURFACE_ALT, dp(12), ACCENT, dp(1)));

        final TextView vibBtn = pill("الاهتزاز: شغال", SURFACE_ALT, TEXT_PRIMARY, 14);
        vibBtn.setGravity(Gravity.CENTER);
        vibBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        vibBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                vibrateOn = !vibrateOn;
                vibBtn.setText(vibrateOn ? "الاهتزاز: شغال" : "الاهتزاز: مقفول");
                vibBtn.setBackground(roundedRect(vibrateOn ? SURFACE_ALT : SURFACE, dp(12),
                        vibrateOn ? ACCENT : 0x22FFFFFF, dp(1)));
            }
        });
        vibBtn.setBackground(roundedRect(SURFACE_ALT, dp(12), ACCENT, dp(1)));

        LinearLayout.LayoutParams cLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        cLeft.setMargins(0, 0, dp(8), 0);
        controls.addView(soundBtn, cLeft);
        controls.addView(vibBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        screen.addView(controls, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return screen;
    }

    private void openFinder(Device d) {
        target = d;
        hasTrendBase = false;
        lastTrendRssi = d.rssi;
        graph.reset();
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
        int sigColor = Signal.color(percent);

        radar.show(percent, lost);
        radar.invalidate();

        detail.setText(title(target));
        detailSub.setText(lost ? "الإشارة مقطوعة…"
                : Signal.distanceLabel(target.rssi) + " • " + Math.round(target.rssi) + " dBm");

        heatLabel.setText(lost ? "الإشارة راحت" : Signal.label(percent));
        heatLabel.setTextColor(lost ? TEXT_MUTED : sigColor);

        if (lost) {
            trendPill.setText("مفقود");
            trendPill.setTextColor(TEXT_MUTED);
        } else {
            if (!hasTrendBase) {
                lastTrendRssi = target.rssi;
                hasTrendBase = true;
            }
            double delta = target.rssi - lastTrendRssi;
            lastTrendRssi = lastTrendRssi + 0.15 * (target.rssi - lastTrendRssi);
            String trend = Signal.trendLabel(delta);
            trendPill.setText(trend);
            if (delta >= 2.0) trendPill.setTextColor(0xFF4ADE80);
            else if (delta <= -2.0) trendPill.setTextColor(0xFFF87171);
            else trendPill.setTextColor(TEXT_MUTED);

            graph.push(percent, sigColor);
        }
    }

    private void refreshList() {
        long now = SystemClock.elapsedRealtime();
        shown.clear();
        int totalSeen = 0;

        if (activeFilter == FILTER_HISTORY) {
            for (DeviceHistory.Entry e : history.all()) {
                Device live = devices.get(e.address);
                Device item;
                if (live != null && now - live.seen < FORGET_AFTER_MS) {
                    item = live;
                } else {
                    item = new Device();
                    item.address = e.address;
                    item.name = e.name;
                    item.maker = e.maker;
                    item.type = e.type;
                    item.rssi = e.lastRssi;
                    item.lastSeenEpochMs = e.lastSeenEpochMs;
                    item.offline = true;
                }
                totalSeen++;
                if (matchesSearch(item)) shown.add(item);
            }
        } else {
            for (Device d : devices.values()) {
                if (now - d.seen >= FORGET_AFTER_MS) continue;
                totalSeen++;
                if (!matchesFilter(d)) continue;
                if (!matchesSearch(d)) continue;
                shown.add(d);
            }

            Collections.sort(shown, new Comparator<Device>() {
                @Override
                public int compare(Device a, Device b) {
                    // Favorites always at top
                    boolean fa = isFavorite(a.address);
                    boolean fb = isFavorite(b.address);
                    if (fa != fb) return fa ? -1 : 1;

                    if (sortBySignal) {
                        int bySignal = Double.compare(b.rssi, a.rssi);
                        if (bySignal != 0) return bySignal;
                    }
                    return Boolean.compare(a.name == null, b.name == null);
                }
            });
        }

        adapter.notifyDataSetChanged();
        emptyHint.setVisibility(totalSeen > 0 && shown.isEmpty() ? View.VISIBLE : View.GONE);
        updateCard();
        if (activeFilter == FILTER_HISTORY) {
            status.setText("السجل: " + shown.size() + " جهاز محفوظ");
        } else if (scanner != null) {
            status.setText("بدوّر… لقيت " + totalSeen + " جهاز"
                    + (shown.size() != totalSeen ? " (معروض " + shown.size() + ")" : ""));
        }
    }

    private boolean matchesFilter(Device d) {
        switch (activeFilter) {
            case FILTER_FAV: return isFavorite(d.address);
            case FILTER_NAMED: return d.name != null || !nickname(d.address).isEmpty();
            case FILTER_AUDIO: return d.type == DeviceType.AUDIO;
            case FILTER_WATCH: return d.type == DeviceType.WATCH;
            case FILTER_PHONE: return d.type == DeviceType.PHONE;
            case FILTER_COMPUTER: return d.type == DeviceType.COMPUTER;
            case FILTER_TV: return d.type == DeviceType.TV;
            case FILTER_INPUT: return d.type == DeviceType.INPUT;
            default: return true;
        }
    }

    private boolean matchesSearch(Device d) {
        if (searchQuery.isEmpty()) return true;
        String t = title(d).toLowerCase(Locale.US);
        String m = d.maker.toLowerCase(Locale.US);
        String a = d.address.toLowerCase(Locale.US);
        String l = d.type.label.toLowerCase(Locale.US);
        return t.contains(searchQuery) || m.contains(searchQuery)
                || a.contains(searchQuery) || l.contains(searchQuery);
    }

    private boolean isFavorite(String address) {
        return prefs.getBoolean("fav_" + address, false);
    }

    private void setFavorite(String address, boolean value) {
        prefs.edit().putBoolean("fav_" + address, value).apply();
    }

    private String nickname(String address) {
        return prefs.getString("nick_" + address, "");
    }

    private void setNickname(String address, String name) {
        if (name.isEmpty()) prefs.edit().remove("nick_" + address).apply();
        else prefs.edit().putString("nick_" + address, name).apply();
    }

    private boolean isWatched(String address) {
        return prefs.getBoolean("watch_" + address, false);
    }

    private void setWatched(String address, boolean value) {
        if (value) prefs.edit().putBoolean("watch_" + address, true).apply();
        else prefs.edit().remove("watch_" + address).apply();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
            }
        }
    }

    private void notifyWatched(final Device d) {
        long now = SystemClock.elapsedRealtime();
        Long prev = lastAlertMs.get(d.address);
        if (prev != null && now - prev < 15000) return;
        lastAlertMs.put(d.address, now);

        if (soundOn && tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 160);
        if (vibrateOn && vibrator != null && vibrator.hasVibrator()) vibrator.vibrate(140);

        final String name = title(d);
        final String msg = "ظهر بالقرب منك (" + Signal.percent(d.rssi) + "% • "
                + Signal.distanceLabel(d.rssi) + ")";

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, "🔔 " + name + " " + msg, Toast.LENGTH_LONG).show();
            }
        });

        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String channelId = "finder_alerts";
            if (Build.VERSION.SDK_INT >= 26) {
                Class<?> chClass = Class.forName("android.app.NotificationChannel");
                Object ch = chClass.getConstructor(String.class, CharSequence.class, int.class)
                        .newInstance(channelId, "تنبيهات القرب", 4);
                NotificationManager.class.getMethod("createNotificationChannel", chClass)
                        .invoke(nm, ch);
            }
            Intent open = new Intent(this, MainActivity.class);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
            Notification.Builder b = new Notification.Builder(this)
                    .setSmallIcon(iconOf(d.type))
                    .setContentTitle("رادار البلوتوث: " + name)
                    .setContentText(msg)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder.class.getMethod("setChannelId", String.class)
                        .invoke(b, channelId);
            }
            nm.notify(d.address.hashCode(), b.build());
        } catch (Exception ignored) {
            // fallback to toast/tone/vibrate already triggered
        }
    }

    private void toggleClassicScan() {
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter bt = manager == null ? null : manager.getAdapter();
        if (bt == null || !bt.isEnabled()) {
            Toast.makeText(this, "افتح البلوتوث الأول", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (classicScanning) {
                bt.cancelDiscovery();
                classicScanning = false;
            } else {
                if (!classicReceiverRegistered) {
                    IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
                    filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
                    registerReceiver(classicReceiver, filter);
                    classicReceiverRegistered = true;
                }
                if (bt.isDiscovering()) bt.cancelDiscovery();
                classicScanning = bt.startDiscovery();
            }
        } catch (SecurityException e) {
            Toast.makeText(this, "محتاج إذن البلوتوث للفحص الكلاسيكي", Toast.LENGTH_SHORT).show();
        }
        updateClassicChip();
    }

    private void stopClassicScan() {
        if (classicScanning) {
            try {
                BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                BluetoothAdapter bt = manager == null ? null : manager.getAdapter();
                if (bt != null && bt.isDiscovering()) bt.cancelDiscovery();
            } catch (SecurityException ignored) {
            }
            classicScanning = false;
            updateClassicChip();
        }
        if (classicReceiverRegistered) {
            try {
                unregisterReceiver(classicReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            classicReceiverRegistered = false;
        }
    }

    private void updateClassicChip() {
        if (classicChip == null) return;
        classicChip.setText(classicScanning ? "كلاسيك…" : "كلاسيك");
        classicChip.setTextColor(classicScanning ? Color.WHITE : TEXT_MUTED);
        classicChip.setBackground(roundedRect(classicScanning ? ACCENT : SURFACE_ALT, dp(16), 0, 0));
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
        stopClassicScan();
        history.save(prefs);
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

    private String title(Device d) {
        String nick = nickname(d.address);
        if (!nick.isEmpty()) return nick;
        if (d.name != null) return d.name;
        return d.maker.isEmpty() ? d.type.label : d.type.label + " " + d.maker;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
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
        view.setTextColor(TEXT_PRIMARY);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private TextView pill(String label, int bgColor, int fgColor, int size) {
        TextView view = text(label, size);
        view.setTextColor(fgColor);
        view.setBackground(roundedRect(bgColor, dp(16), 0, 0));
        view.setPadding(dp(12), dp(6), dp(12), dp(6));
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
