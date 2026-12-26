package com.moustafa.finder;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks the latest GitHub release and installs its APK. */
final class Updater {
    private static final String LATEST =
            "https://api.github.com/repos/Moustafa-ai/Finderapp/releases/latest";
    private static final int FLAG_MUTABLE = 0x02000000; // API 31

    private final Activity activity;
    private boolean busy;

    Updater(Activity activity) {
        this.activity = activity;
    }

    static String installedVersion(Activity activity) {
        try {
            return activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    void check() {
        if (busy) return;
        busy = true;
        toast("بشوف فيه تحديث ولا لأ…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpURLConnection c = open(LATEST);
                    int code = c.getResponseCode();
                    if (code == 404) {
                        finish("لسه مفيش أي إصدار منشور على GitHub");
                        return;
                    }
                    if (code != 200) throw new IOException("HTTP " + code);
                    JSONObject release = new JSONObject(read(c.getInputStream()));
                    final String tag = release.getString("tag_name");
                    if (!Signal.isNewer(tag, installedVersion(activity))) {
                        finish("معاك أحدث نسخة (" + installedVersion(activity) + ")");
                        return;
                    }
                    JSONArray assets = release.getJSONArray("assets");
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        if (asset.getString("name").endsWith(".apk")) {
                            offer(tag, asset.getString("browser_download_url"));
                            return;
                        }
                    }
                    finish("الإصدار " + tag + " مفيهوش ملف APK");
                } catch (Exception e) {
                    finish("معرفتش أوصل للتحديث: " + e.getMessage());
                }
            }
        }).start();
    }

    private void offer(final String tag, final String url) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                busy = false;
                if (activity.isFinishing()) return;
                new AlertDialog.Builder(activity)
                        .setTitle("فيه تحديث " + tag)
                        .setMessage("تنزله وتثبته دلوقتي؟")
                        .setPositiveButton("حدّث", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                install(url);
                            }
                        })
                        .setNegativeButton("بعدين", null)
                        .show();
            }
        });
    }

    private void install(final String url) {
        if (busy) return;
        busy = true;
        toast("بنزّل التحديث…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
                PackageInstaller.Session session = null;
                try {
                    int id = installer.createSession(new PackageInstaller.SessionParams(
                            PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                    session = installer.openSession(id);
                    HttpURLConnection c = open(url);
                    if (c.getResponseCode() != 200) {
                        throw new IOException("HTTP " + c.getResponseCode());
                    }
                    try (InputStream in = c.getInputStream();
                         OutputStream out = session.openWrite("update.apk", 0, -1)) {
                        copy(in, out);
                        session.fsync(out);
                    }
                    Intent result = new Intent(activity, InstallReceiver.class);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? FLAG_MUTABLE : 0);
                    session.commit(PendingIntent.getBroadcast(activity, id, result, flags)
                            .getIntentSender());
                    session.close();
                    busy = false;
                } catch (Exception e) {
                    if (session != null) session.abandon();
                    finish("التحديث فشل: " + e.getMessage());
                }
            }
        }).start();
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Finderapp");
        return c;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }

    private static String read(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(stream, out);
            return out.toString("UTF-8");
        }
    }

    private void finish(final String message) {
        busy = false;
        toast(message);
    }

    private void toast(final String message) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
