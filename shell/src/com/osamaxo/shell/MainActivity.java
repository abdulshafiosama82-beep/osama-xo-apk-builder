package com.osamaxo.shell;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.ValueCallback;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<Integer, Pending> pending = new HashMap<Integer, Pending>();
    private int nextCode = 1000;

    private static class Pending {
        String reqId;
        Runnable action;
        Pending(String reqId, Runnable action) { this.reqId = reqId; this.action = action; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        try { root.setBackgroundColor(Color.parseColor(Config.SPLASH)); } catch (Exception ignored) { }
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        // never land on a stale page: assets are always re-read, no HTTP/back-forward cache
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.clearCache(true);
        web.clearHistory();

        web.addJavascriptInterface(new Bridge(), "__OsamaBridge");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                injectShim();
            }
        });
        web.loadUrl("file:///android_asset/www/" + Config.START_FILE);
    }

    private void injectShim() {
        try {
            InputStream in = getAssets().open("osama-native.js");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            web.evaluateJavascript(sb.toString(), null);
        } catch (Exception ignored) { }
    }

    @Override
    public void onBackPressed() {
        if (!Config.BACK_BUTTON || web == null) {
            super.onBackPressed();
            return;
        }
        // The page owns the navigation order (panel -> editor -> project -> home).
        // It answers true when it handled the press; false (or no baniBack) means leave the app.
        final String js = "(function(){try{if(typeof window.baniBack!=='function')return false;return window.baniBack()===true;}catch(e){return false;}})()";
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                if (!"true".equals(value)) finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (web != null) {
            try { web.destroy(); } catch (Exception ignored) { }
        }
    }

    // ---------- bridge plumbing ----------

    private void resolve(String reqId, String json) {
        if (reqId == null) return;
        final String js = "window.__osamaResolve(" + JSONObject.quote(reqId) + "," + JSONObject.quote(json) + ")";
        ui.post(new Runnable() {
            @Override public void run() { web.evaluateJavascript(js, null); }
        });
    }

    private static String ok(Object data) {
        try {
            JSONObject o = new JSONObject();
            o.put("code", "OK");
            o.put("data", data == null ? JSONObject.NULL : data);
            return o.toString();
        } catch (Exception e) {
            return "{\"code\":\"ERROR\",\"message\":\"json\"}";
        }
    }

    private static String code(String c, String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("code", c);
            if (message != null) o.put("message", message);
            return o.toString();
        } catch (Exception e) {
            return "{\"code\":\"ERROR\"}";
        }
    }

    private boolean granted(String perm) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean allGranted(String[] perms) {
        for (String p : perms) if (!granted(p)) return false;
        return true;
    }

    /** Runs action when the permissions are granted; otherwise explains in Arabic and asks. */
    private String withPermissions(String module, String reqId, String[] perms, String arabic, Runnable action) {
        if (allGranted(perms)) {
            action.run();
            return code("PENDING", null);
        }
        final int req = nextCode++;
        pending.put(req, new Pending(reqId, action));
        final String[] p = perms;
        new AlertDialog.Builder(this)
                .setTitle("إذن مطلوب")
                .setMessage(arabic)
                .setPositiveButton("تمام", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        requestPermissions(p, req);
                    }
                })
                .setNegativeButton("لأ", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Pending pd = pending.remove(req);
                        if (pd != null) resolve(pd.reqId, code("DENIED", "الإذن مرفوض"));
                    }
                })
                .show();
        return code("PENDING", null);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        Pending pd = pending.remove(req);
        if (pd == null) return;
        boolean all = true;
        for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) all = false;
        if (all) pd.action.run();
        else resolve(pd.reqId, code("DENIED", "الإذن مرفوض"));
    }

    private boolean hasModule(String name) {
        if ("wifi".equals(name)) return Config.MODULE_WIFI;
        if ("bluetooth".equals(name)) return Config.MODULE_BLUETOOTH;
        if ("notify".equals(name)) return Config.MODULE_NOTIFY;
        if ("torch".equals(name)) return Config.MODULE_TORCH;
        if ("vibrate".equals(name)) return Config.MODULE_VIBRATE;
        if ("device".equals(name)) return Config.MODULE_DEVICE;
        return false;
    }

    private String missing(String module) {
        return code("UNAVAILABLE", "الوحدة «" + module + "» مش مضافة في التطبيق ده");
    }

    // ---------- JavascriptInterface ----------

    public class Bridge {

        @JavascriptInterface
        public String wifiAvailable() {
            if (!Config.MODULE_WIFI) return missing("wifi");
            try {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                return ok(wm != null && wm.isWifiEnabled());
            } catch (Exception e) {
                return code("ERROR", "مش قادر أقرأ حالة الواي فاي");
            }
        }

        @JavascriptInterface
        public String wifiScan(final String reqId) {
            if (!Config.MODULE_WIFI) return missing("wifi");
            String[] perms = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, "android.permission.NEARBY_WIFI_DEVICES"}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
            return withPermissions("wifi", reqId, perms,
                    "أندرويد بيطلب إذن الموقع عشان أي تطبيق يقرأ أسماء شبكات الواي فاي حواليه. التطبيق مش بيحفظ مكانك ومش بيبعته لحاجة.",
                    new Runnable() {
                        @Override public void run() {
                            final WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                            if (wm == null) {
                                resolve(reqId, code("UNAVAILABLE", "الجهاز مش بيدعم واي فاي"));
                                return;
                            }
                            try { wm.startScan(); } catch (Exception ignored) { }
                            ui.postDelayed(new Runnable() {
                                @Override public void run() {
                                    try {
                                        List<ScanResult> res = wm.getScanResults();
                                        JSONArray arr = new JSONArray();
                                        if (res != null) {
                                            for (ScanResult r : res) {
                                                JSONObject o = new JSONObject();
                                                o.put("ssid", cleanSsid(r.SSID));
                                                o.put("bssid", r.BSSID == null ? "" : r.BSSID);
                                                o.put("rssi", r.level);
                                                o.put("frequency", r.frequency);
                                                int cw = 0;
                                                if (Build.VERSION.SDK_INT >= 23) cw = r.channelWidth;
                                                o.put("channelWidth", cw);
                                                o.put("capabilities", r.capabilities == null ? "" : r.capabilities);
                                                arr.put(o);
                                            }
                                        }
                                        resolve(reqId, ok(arr));
                                    } catch (Exception e) {
                                        resolve(reqId, code("ERROR", "مش قادر أقرأ نتيجة المسح"));
                                    }
                                }
                            }, 1800);
                        }
                    });
        }

        @JavascriptInterface
        public String bluetoothScan(final String reqId) {
            if (!Config.MODULE_BLUETOOTH) return missing("bluetooth");
            String[] perms = Build.VERSION.SDK_INT >= 31
                    ? new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"}
                    : new String[]{};
            return withPermissions("bluetooth", reqId, perms,
                    "أندرويد بيطلب إذن الأجهزة القريبة عشان التطبيق يشوف أجهزة البلوتوث حواليك. مش بيوصلك بأي جهاز لوحده.",
                    new Runnable() {
                        @Override public void run() {
                            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                            final BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
                            if (ad == null) {
                                resolve(reqId, code("UNAVAILABLE", "الجهاز مش بيدعم بلوتوث"));
                                return;
                            }
                            try {
                                if (!ad.isEnabled()) {
                                    resolve(reqId, code("UNAVAILABLE", "البلوتوث مقفول"));
                                    return;
                                }
                            } catch (Exception e) {
                                resolve(reqId, code("DENIED", "محتاج إذن البلوتوث"));
                                return;
                            }
                            final List<BluetoothDevice> found = new ArrayList<BluetoothDevice>();
                            final BroadcastReceiver rec = new BroadcastReceiver() {
                                @Override public void onReceive(Context c, Intent i) {
                                    try {
                                        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                                        if (d != null) found.add(d);
                                    } catch (Exception ignored) { }
                                }
                            };
                            try {
                                registerReceiver(rec, new IntentFilter(BluetoothDevice.ACTION_FOUND));
                                ad.startDiscovery();
                            } catch (Exception e) {
                                resolve(reqId, code("DENIED", "محتاج إذن البلوتوث"));
                                return;
                            }
                            ui.postDelayed(new Runnable() {
                                @Override public void run() {
                                    try { unregisterReceiver(rec); } catch (Exception ignored) { }
                                    try { ad.cancelDiscovery(); } catch (Exception ignored) { }
                                    try {
                                        JSONArray arr = new JSONArray();
                                        Map<String, Boolean> seen = new HashMap<String, Boolean>();
                                        for (BluetoothDevice d : found) {
                                            String addr = d.getAddress();
                                            if (addr == null || seen.containsKey(addr)) continue;
                                            seen.put(addr, true);
                                            JSONObject o = new JSONObject();
                                            String nm = null;
                                            try { nm = d.getName(); } catch (Exception ignored) { }
                                            o.put("name", nm == null ? "" : nm);
                                            o.put("address", addr);
                                            o.put("rssi", 0);
                                            arr.put(o);
                                        }
                                        resolve(reqId, ok(arr));
                                    } catch (Exception e) {
                                        resolve(reqId, code("ERROR", "مسح البلوتوث فشل"));
                                    }
                                }
                            }, 8000);
                        }
                    });
        }

        @JavascriptInterface
        public String notifyPermission() {
            if (!Config.MODULE_NOTIFY) return missing("notify");
            if (Build.VERSION.SDK_INT < 33) return ok("granted");
            return ok(granted("android.permission.POST_NOTIFICATIONS") ? "granted" : "prompt");
        }

        @JavascriptInterface
        public String notifyRequest(final String reqId) {
            if (!Config.MODULE_NOTIFY) return missing("notify");
            if (Build.VERSION.SDK_INT < 33) {
                resolve(reqId, ok("granted"));
                return code("PENDING", null);
            }
            return withPermissions("notify", reqId,
                    new String[]{"android.permission.POST_NOTIFICATIONS"},
                    "عشان يبعتلك تنبيهات، محتاج إذن الإشعارات. من غيره مش هيقدر ينبهك بحاجة.",
                    new Runnable() {
                        @Override public void run() { resolve(reqId, ok("granted")); }
                    });
        }

        @JavascriptInterface
        public String notifyShow(final String reqId, final String title, final String body) {
            if (!Config.MODULE_NOTIFY) return missing("notify");
            if (Build.VERSION.SDK_INT >= 33 && !granted("android.permission.POST_NOTIFICATIONS")) {
                return code("DENIED", "إذن الإشعارات مرفوض");
            }
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm == null) return code("UNAVAILABLE", "الجهاز مش بيدعم الإشعارات");
                if (Build.VERSION.SDK_INT >= 26) {
                    NotificationChannel ch = new NotificationChannel("osama_default", Config.APP_NAME,
                            NotificationManager.IMPORTANCE_DEFAULT);
                    nm.createNotificationChannel(ch);
                }
                Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                        ? new Notification.Builder(MainActivity.this, "osama_default")
                        : new Notification.Builder(MainActivity.this);
                nb.setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title == null ? Config.APP_NAME : title)
                        .setContentText(body == null ? "" : body)
                        .setAutoCancel(true);
                nm.notify((int) (System.currentTimeMillis() % 100000), nb.build());
                return ok(true);
            } catch (Exception e) {
                return code("ERROR", "مش قادر أبعت الإشعار");
            }
        }

        @JavascriptInterface
        public String torchOn(final String reqId) {
            return torch(reqId, true);
        }

        @JavascriptInterface
        public String torchOff(final String reqId) {
            return torch(reqId, false);
        }

        @JavascriptInterface
        public String torchState() {
            if (!Config.MODULE_TORCH) return missing("torch");
            return ok(torchOn);
        }

        @JavascriptInterface
        public String vibrateBuzz(final String reqId, final String ms) {
            if (!Config.MODULE_VIBRATE) return missing("vibrate");
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null || !v.hasVibrator()) return code("UNAVAILABLE", "الجهاز مش بيدعم الاهتزاز");
                int d = 200;
                try { d = Integer.parseInt(ms); } catch (Exception ignored) { }
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createOneShot(d, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(d);
                }
                return ok(true);
            } catch (Exception e) {
                return code("ERROR", "الاهتزاز فشل");
            }
        }

        @JavascriptInterface
        public String deviceInfo(final String reqId) {
            if (!Config.MODULE_DEVICE) return missing("device");
            try {
                JSONObject o = new JSONObject();
                o.put("model", Build.MODEL == null ? "" : Build.MODEL);
                o.put("android", Build.VERSION.SDK_INT);
                int level = -1;
                boolean charging = false;
                try {
                    BatteryManager bm = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
                    if (bm != null) level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (bi != null) {
                        int st = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                        charging = st == BatteryManager.BATTERY_STATUS_CHARGING
                                || st == BatteryManager.BATTERY_STATUS_FULL;
                    }
                } catch (Exception ignored) { }
                o.put("battery", level);
                o.put("charging", charging);
                resolve(reqId, ok(o));
                return code("PENDING", null);
            } catch (Exception e) {
                return code("ERROR", "مش قادر أقرأ بيانات الجهاز");
            }
        }
    }

    private boolean torchOn = false;

    private String torch(final String reqId, final boolean on) {
        if (!Config.MODULE_TORCH) return missing("torch");
        return withPermissions("torch", reqId,
                new String[]{Manifest.permission.CAMERA},
                "عشان أشغّل الكشاف محتاج إذن الكاميرا. التطبيق مش بيصوّر ولا بيحفظ أي صورة.",
                new Runnable() {
                    @Override public void run() {
                        try {
                            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                            if (cm == null) {
                                resolve(reqId, code("UNAVAILABLE", "مفيش كاميرا"));
                                return;
                            }
                            String id = null;
                            for (String c : cm.getCameraIdList()) {
                                CameraCharacteristics ch = cm.getCameraCharacteristics(c);
                                Boolean flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                                Integer lens = ch.get(CameraCharacteristics.LENS_FACING);
                                if (Boolean.TRUE.equals(flash)
                                        && (lens == null || lens == CameraCharacteristics.LENS_FACING_BACK)) {
                                    id = c;
                                    break;
                                }
                            }
                            if (id == null) {
                                resolve(reqId, code("UNAVAILABLE", "الجهاز ده مفيش فيه كشاف"));
                                return;
                            }
                            cm.setTorchMode(id, on);
                            torchOn = on;
                            resolve(reqId, ok(true));
                        } catch (Exception e) {
                            resolve(reqId, code("ERROR", "الكشاف مشتغلش"));
                        }
                    }
                });
    }

    private static String cleanSsid(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1);
        return t;
    }
}
