package com.xiaofujia.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.View;
import android.media.MediaScannerConnection;
import android.provider.MediaStore;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Bundle;
import android.telephony.TelephonyManager;
import android.telephony.SubscriptionManager;
import android.telephony.SubscriptionInfo;
import android.text.TextUtils;
import java.util.LinkedHashSet;
import java.util.Set;
import android.text.InputType;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.URLUtil;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int FILE_CHOOSER = 1001;
    private static final int REQ_PERMISSIONS = 2001;
    private static final int REQ_GEO = 3001;

    private WebView web;
    private SharedPreferences prefs;
    private ValueCallback<Uri[]> fileCallback;
    private GeolocationPermissions.Callback geoCallback = null;
    private String geoOrigin = "";
    private boolean triedFallback = false;
    private ProgressBar progressBar;
    private long lastBackAt = 0;
    private static final String FALLBACK_SERVER = "https://xiaofujia.m78xyddj.workers.dev";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("xfj", MODE_PRIVATE);

        web = new WebView(this);
        web.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        root.addView(web);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (3 * getResources().getDisplayMetrics().density));
        plp.gravity = Gravity.TOP;
        root.addView(progressBar, plp);
        setContentView(root);
        try {
            Display display = getWindowManager().getDefaultDisplay();
            Display.Mode cur = display.getMode();
            Display.Mode[] modes = display.getSupportedModes();
            Display.Mode best = cur;
            if (cur != null && modes != null) {
                for (Display.Mode m : modes) {
                    if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate()) best = m;
                }
            }
            if (best != null) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = best.getModeId();
                getWindow().setAttributes(lp);
            }
        } catch (Exception ignored) {}
        getWindow().setStatusBarColor(Color.parseColor("#E8FBEF"));
        getWindow().setNavigationBarColor(Color.WHITE);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setDatabaseEnabled(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setOffscreenPreRaster(false);
        s.setLoadsImagesAutomatically(true);
        s.setUserAgentString(s.getUserAgentString() + " JileyuanApp/2.0.8");
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setBackgroundColor(Color.parseColor("#F5F8F5"));
        try { web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); } catch (Exception ignored) {}

        web.addJavascriptInterface(new Bridge(), "AndroidApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return true;
                if (url.startsWith("http://") || url.startsWith("https://")) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                injectPhone();
            }

            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                // 主页面加载失败：先自动切换备用直连线路，仍失败再弹出地址设置
                if (request != null && request.isForMainFrame()) {
                    String cur = view.getUrl() == null ? "" : view.getUrl();
                    if (!triedFallback && !cur.startsWith(FALLBACK_SERVER)) {
                        triedFallback = true;
                        view.loadUrl(FALLBACK_SERVER);
                    } else {
                        askServer();
                    }
                }
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                try {
                    if (url == null) return;
                    if (url.startsWith("blob:") || url.startsWith("data:")) return;
                    String fileName = URLUtil.guessFileName(url, contentDisposition, mimetype);
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
                    if (mimetype != null) req.setMimeType(mimetype);
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    req.setTitle(fileName);
                    req.setDescription("极乐园下载");
                    if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                        req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                    }
                    DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    dm.enqueue(req);
                    Toast.makeText(MainActivity.this, "开始下载：" + fileName, Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar != null) {
                    progressBar.setProgress(newProgress);
                    progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                }
            }

            /** 用应用自己的弹窗替换 WebView 默认弹窗，避免弹窗标题显示网站地址 */
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("极乐园")
                        .setMessage(message)
                        .setPositiveButton("确定", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.confirm())
                        .setCancelable(true)
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("极乐园")
                        .setMessage(message)
                        .setPositiveButton("确定", (d, w) -> result.confirm())
                        .setNegativeButton("取消", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .setCancelable(true)
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, final JsPromptResult result) {
                final EditText input = new EditText(MainActivity.this);
                input.setInputType(InputType.TYPE_CLASS_TEXT);
                input.setHint("");
                if (defaultValue != null) {
                    input.setText(defaultValue);
                    input.setSelection(input.getText().length());
                }
                int pad = (int) (20 * getResources().getDisplayMetrics().density);
                FrameLayout wrap = new FrameLayout(MainActivity.this);
                wrap.setPadding(pad, pad / 2, pad, 0);
                wrap.addView(input);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("极乐园")
                        .setMessage(message)
                        .setView(wrap)
                        .setPositiveButton("确定", (d, w) -> result.confirm(input.getText().toString()))
                        .setNegativeButton("取消", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .setCancelable(true)
                        .show();
                return true;
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean ok = true;
                        for (String res : request.getResources()) {
                            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) ok = false;
                            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                                    && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) ok = false;
                        }
                        if (ok) request.grant(request.getResources());
                        else request.deny();
                    }
                });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(final String origin, final GeolocationPermissions.Callback callback) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                        if (ok) {
                            callback.invoke(origin, true, false);
                            return;
                        }
                        if (geoCallback != null) {
                            try { geoCallback.invoke(geoOrigin, false, false); } catch (Exception ignored) {}
                        }
                        geoCallback = callback;
                        geoOrigin = origin == null ? "" : origin;
                        requestPermissions(new String[]{
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                        }, REQ_GEO);
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                }
                fileCallback = callback;
                boolean mediaOnly = false;
                boolean wantsImages = false;
                boolean wantsVideos = false;
                boolean multiple = true;
                try {
                    if (params != null) {
                        String[] accepts = params.getAcceptTypes();
                        if (accepts != null) {
                            for (String a : accepts) {
                                if (a == null) continue;
                                String low = a.toLowerCase();
                                if (low.startsWith("image/") || low.contains("image")) { wantsImages = true; mediaOnly = true; }
                                if (low.startsWith("video/") || low.contains("video")) { wantsVideos = true; mediaOnly = true; }
                            }
                        }
                        multiple = params.getMode() != FileChooserParams.MODE_OPEN;
                    }
                } catch (Exception ignored) {
                }
                if (mediaOnly) {
                    if (wantsImages && wantsVideos) {
                        // 同时允许图片和视频：使用系统文件选择器并限定 MIME 类型
                        Intent both = new Intent(Intent.ACTION_GET_CONTENT);
                        both.addCategory(Intent.CATEGORY_OPENABLE);
                        both.setType("*/*");
                        both.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                        both.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                        try {
                            startActivityForResult(Intent.createChooser(both, "选择照片或视频"), FILE_CHOOSER);
                            return true;
                        } catch (Exception e) {
                            // fallback 到图库图片选择
                        }
                    }
                    // 只有图片或只有视频：调用系统图库
                    Intent gallery = new Intent(Intent.ACTION_PICK);
                    if (wantsVideos && !wantsImages) {
                        gallery.setDataAndType(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*");
                    } else {
                        gallery.setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
                    }
                    gallery.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                    try {
                        startActivityForResult(gallery, FILE_CHOOSER);
                        return true;
                    } catch (Exception e) {
                        Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                        fallback.addCategory(Intent.CATEGORY_OPENABLE);
                        fallback.setType(wantsVideos && !wantsImages ? "video/*" : "image/*");
                        fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                        try {
                            startActivityForResult(Intent.createChooser(fallback, "选择照片"), FILE_CHOOSER);
                            return true;
                        } catch (Exception e2) {
                            fileCallback = null;
                            callback.onReceiveValue(null);
                            return false;
                        }
                    }
                }
                // 文件按钮：打开系统文件选择器
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                try {
                    startActivityForResult(Intent.createChooser(intent, "选择文件"), FILE_CHOOSER);
                } catch (Exception e) {
                    fileCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });

        String server = prefs.getString("server", "");
        if (server.isEmpty()) {
            String baked = BuildConfig.DEFAULT_SERVER == null ? "" : BuildConfig.DEFAULT_SERVER.trim();
            if (baked.startsWith("http://") || baked.startsWith("https://")) {
                prefs.edit().putString("server", baked).apply();
                server = baked;
            }
        }
        if (server.isEmpty()) {
            askServer();
        } else {
            web.loadUrl(server);
        }

        requestAppPermissions();
    }

    /** 启动时向用户申请“存储/照片视频”和“手机号”相关权限，像真实 App 一样 */
    private void requestAppPermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_MEDIA_IMAGES);
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_MEDIA_VIDEO);
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_PHONE_STATE);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA);
        if (Build.VERSION.SDK_INT >= 26 && checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_PHONE_NUMBERS);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMISSIONS);
        } else {
            readPhoneNumber();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_GEO) {
            boolean geoOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (geoCallback != null) {
                geoCallback.invoke(geoOrigin, geoOk, false);
                geoCallback = null;
            }
            return;
        }
        if (requestCode == REQ_PERMISSIONS) {
            boolean phoneOk = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED;
            if (!phoneOk) {
                // 必须授予手机号权限，否则强制退出
                android.widget.Toast.makeText(this, "必须授予手机号权限才能使用极乐园", android.widget.Toast.LENGTH_LONG).show();
                finishAffinity();
                return;
            }
            readPhoneNumber();
        }
    }

    private void addPhoneNumber(Set<String> nums, String raw) {
        if (raw == null) return;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.startsWith("86") && digits.length() == 13) digits = digits.substring(2);
        if (digits.length() == 11 && digits.startsWith("1")) nums.add(digits);
    }

    /** 读取本机所有 SIM 卡号码，第一张作为默认账号手机号，全部号码上传给网页 */
    private void readPhoneNumber() {
        try {
            boolean phoneOk = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED;
            if (!phoneOk) { injectPhone(); return; }
            TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (tm == null) { injectPhone(); return; }
            Set<String> nums = new LinkedHashSet<>();
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    SubscriptionManager sm = (SubscriptionManager) getSystemService(TELEPHONY_SUBSCRIPTION_SERVICE);
                    if (sm != null) {
                        List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                        if (subs != null) {
                            for (SubscriptionInfo si : subs) {
                                try {
                                    TelephonyManager tm2 = tm.createForSubscriptionId(si.getSubscriptionId());
                                    addPhoneNumber(nums, tm2.getLine1Number());
                                } catch (Exception ignored) {}
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
            try { addPhoneNumber(nums, tm.getLine1Number()); } catch (Exception ignored) {}
            if (!nums.isEmpty()) {
                String first = nums.iterator().next();
                prefs.edit().putString("phones", TextUtils.join(",", nums)).putString("phone", first).apply();
            } else {
                // 已授权但没有插卡/运营商未写入号码：清空旧缓存号码，交给网页手动输入
                prefs.edit().remove("phones").remove("phone").apply();
            }
            injectPhone();
        } catch (Exception ignored) {
            injectPhone();
        }
    }

    /** 把本机所有号码注入网页；网页通过 window.__onAndroidPhones 接收并自动上传 */
    private void injectPhone() {
        if (web == null) return;
        String phonesStr = prefs.getString("phones", "");
        final String first = prefs.getString("phone", "");
        final Set<String> nums = new LinkedHashSet<>();
        if (phonesStr != null && !phonesStr.isEmpty()) {
            for (String x : phonesStr.split(",")) addPhoneNumber(nums, x);
        }
        addPhoneNumber(nums, first);
        final StringBuilder arr = new StringBuilder("[");
        boolean firstItem = true;
        for (String n : nums) {
            if (!firstItem) arr.append(",");
            firstItem = false;
            arr.append("\"").append(n).append("\"");
        }
        arr.append("]");
        final boolean phoneOk = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) return;
                String js = "(function(){try{var a=" + arr + ";var ok=" + (phoneOk ? "true" : "false") + ";if(window.__onAndroidPhones){window.__onAndroidPhones(a,ok);return;}if(!a.length)return;var p=a[0];['regPhone','loginAccount'].forEach(function(id){var i=document.getElementById(id);if(i&&!i.value){i.value=p;i.dispatchEvent(new Event('input',{bubbles:true}));}});}catch(e){}})()";
                web.evaluateJavascript(js, null);
            }
        });
    }

    /** 网页里通过 window.AndroidApp 读写服务器地址和本机号码 */
    private class Bridge {
        @JavascriptInterface
        public String getServer() {
            return prefs.getString("server", "");
        }

        @JavascriptInterface
        public String getPhone() {
            return prefs.getString("phone", "");
        }

        @JavascriptInterface
        public String getPhones() {
            String list = prefs.getString("phones", "");
            if (list == null || list.isEmpty()) {
                String one = prefs.getString("phone", "");
                return one == null ? "" : one;
            }
            return list;
        }

        @JavascriptInterface
        public boolean hasPhonePermission() {
            return checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public String getVersion() {
            return "2.0.8";
        }

        @JavascriptInterface
        public String getAppVersion() {
            return "2.0.8";
        }

        @JavascriptInterface
        public String getOsType() {
            return "Android";
        }

        @JavascriptInterface
        public String getOsVersion() {
            return Build.VERSION.RELEASE == null ? String.valueOf(Build.VERSION.SDK_INT) : Build.VERSION.RELEASE;
        }

        @JavascriptInterface
        public String getOsSdk() {
            return String.valueOf(Build.VERSION.SDK_INT);
        }

        @JavascriptInterface
        public String getDeviceModel() {
            String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
            String model = Build.MODEL == null ? "" : Build.MODEL.trim();
            if (!maker.isEmpty() && model.toLowerCase().startsWith(maker.toLowerCase())) return model;
            return (maker + " " + model).trim();
        }

        @JavascriptInterface
        public void saveBase64(final String data, final String filename, final String mime) {
            try {
                String b64 = data == null ? "" : data;
                int comma = b64.indexOf(',');
                if (b64.startsWith("data:") && comma > 0) b64 = b64.substring(comma + 1);
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                String name = (filename == null || filename.trim().isEmpty()) ? ("jileyuan-" + System.currentTimeMillis() + ".png") : filename.trim();
                String mt = (mime == null || mime.trim().isEmpty()) ? "image/png" : mime.trim();
                boolean isVideo = mt.startsWith("video/");
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mt);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, (isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/Jileyuan");
                    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri coll = isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                    Uri uri = getContentResolver().insert(coll, v);
                    if (uri == null) throw new Exception("insert failed");
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os == null) throw new Exception("open failed");
                        os.write(bytes);
                        os.flush();
                    }
                    v.clear();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, v, null, null);
                    final String msg = "已保存到相册：" + name;
                    runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); } });
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES), "Jileyuan");
                    if (!dir.exists()) dir.mkdirs();
                    File f = new File(dir, name);
                    try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(bytes); }
                    MediaScannerConnection.scanFile(MainActivity.this, new String[]{f.getAbsolutePath()}, new String[]{mt}, null);
                    final String msg = "已保存到相册：" + name;
                    runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); } });
                }
            } catch (Exception e) {
                final String em = e.getMessage() == null ? "" : e.getMessage();
                runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, "保存失败：" + em, Toast.LENGTH_SHORT).show(); } });
            }
        }

        @JavascriptInterface
        public void downloadUrl(final String url, final String filename) {
            if (url == null) return;
            if (url.startsWith("blob:") || url.startsWith("data:")) return;
            try {
                String name = (filename == null || filename.trim().isEmpty()) ? URLUtil.guessFileName(url, null, null) : filename.trim();
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setTitle(name);
                req.setDescription("极乐园下载");
                if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                }
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                dm.enqueue(req);
                final String msg = "开始下载：" + name;
                runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); } });
            } catch (Exception e) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
            }
        }

        @JavascriptInterface
        public void openExternal(final String url) {
            if (url == null) return;
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void shareText(String text) {
            try {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
                Intent chooser = Intent.createChooser(send, "分享到");
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(chooser);
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void setServer(String url) {
            if (url == null) return;
            final String clean = url.trim();
            if (!clean.startsWith("http://") && !clean.startsWith("https://")) return;
            prefs.edit().putString("server", clean).apply();
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    web.loadUrl(clean);
                }
            });
        }
    }

    private void askServer() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://你的服务地址");
        input.setText("");

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("连接极乐园")
                .setMessage("填写服务器地址")
                .setView(wrap)
                .setCancelable(false)
                .setPositiveButton("进入", (d, w) -> {
                    String url = input.getText().toString().trim();
                    if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
                    prefs.edit().putString("server", url).apply();
                    web.loadUrl(url);
                })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != FILE_CHOOSER) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        if (fileCallback == null) return;
        Uri[] results = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                results = new Uri[n];
                for (int i = 0; i < n; i++) {
                    results[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(results);
        fileCallback = null;
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackAt < 2000) {
            super.onBackPressed();
            return;
        }
        lastBackAt = now;
        Toast.makeText(this, "再按一次退出极乐园", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.resumeTimers();
            web.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.onPause();
            web.pauseTimers();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("AndroidApp");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
