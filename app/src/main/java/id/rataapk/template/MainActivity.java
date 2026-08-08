package id.rataapk.template;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    public static final String EXTRA_MODE = "extra_mode";
    public static final String MODE_ADMIN = "admin";
    public static final String MODE_USER = "user";

    private static final int REQ_PERMISSIONS = 1001;

    private String mode = MODE_USER;
    private WebView webView;
    private String startHost = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mode = getIntent().getStringExtra(EXTRA_MODE);
        if (mode == null) mode = MODE_USER;

        terapkanOrientasi();

        Toolbar toolbar = findViewById(R.id.toolbarMain);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            String judul = getString(R.string.app_name)
                    + (MODE_ADMIN.equals(mode) ? " \u2022 " + getString(R.string.admin_mode_badge) : "");
            getSupportActionBar().setTitle(judul);
        }

        String startUrl = ConfigLoader.startUrl(this);
        startHost = Uri.parse(startUrl).getHost();

        webView = findViewById(R.id.webView);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                // Dipanggil di Android lama (< API 24) yang tidak punya overload WebResourceRequest
                return handleUrl(Uri.parse(url));
            }
        });

        // Izinkan WebView minta akses kamera/mic (getUserMedia) kalau izin native sudah kita berikan
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }
        });

        SwipeRefreshLayout swipeRefresh = findViewById(R.id.swipeRefresh);
        boolean pullToRefresh = ConfigLoader.pullToRefresh(this);
        swipeRefresh.setEnabled(pullToRefresh);
        if (pullToRefresh) {
            swipeRefresh.setOnRefreshListener(() -> {
                webView.reload();
                swipeRefresh.setRefreshing(false);
            });
        }

        bangunMenuNavigasi();
        mintaIzinRuntime();

        webView.loadUrl(startUrl);
    }

    /** true = ditangani WebView sendiri (return true), false = biarkan WebView proses default. */
    private boolean handleUrl(Uri uri) {
        String scheme = uri.getScheme();
        if (scheme == null) return false;

        if (!scheme.startsWith("http")) {
            // skema non-http (tel:, mailto:, whatsapp:, intent:, dll) -> selalu lempar ke app luar
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception ignored) {
            }
            return true;
        }

        boolean domainLuar = startHost != null && uri.getHost() != null && !uri.getHost().equalsIgnoreCase(startHost);
        boolean bukaDiBrowser = "browser".equals(ConfigLoader.externalLinksMode(this));

        if (domainLuar && bukaDiBrowser) {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
            return true;
        }
        return false; // tetap di WebView
    }

    private void terapkanOrientasi() {
        String orientasi = ConfigLoader.orientation(this);
        switch (orientasi) {
            case "landscape":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
                break;
            case "sensor":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
                break;
            case "portrait":
            default:
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
    }

    private void bangunMenuNavigasi() {
        List<String[]> items = ConfigLoader.menuItems(this);
        if (items.isEmpty()) return;

        View menuScroll = findViewById(R.id.menuScroll);
        android.widget.LinearLayout container = findViewById(R.id.menuContainer);
        menuScroll.setVisibility(View.VISIBLE);

        for (String[] item : items) {
            TextView chip = new TextView(this);
            chip.setText(item[0]);
            chip.setPadding(28, 14, 28, 14);
            chip.setTextColor(getResources().getColor(R.color.rata_primary));
            chip.setBackgroundResource(android.R.drawable.btn_default_small);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(10);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> webView.loadUrl(item[1]));
            container.addView(chip);
        }
    }

    private void mintaIzinRuntime() {
        List<String> dipilih = ConfigLoader.permissions(this);
        List<String> androidPerms = new ArrayList<>();

        if (dipilih.contains("camera")) androidPerms.add(Manifest.permission.CAMERA);
        if (dipilih.contains("mic")) androidPerms.add(Manifest.permission.RECORD_AUDIO);
        if (dipilih.contains("location")) {
            androidPerms.add(Manifest.permission.ACCESS_FINE_LOCATION);
            androidPerms.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (dipilih.contains("storage") && Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            androidPerms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (dipilih.contains("notifications") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            androidPerms.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        List<String> belumDiberi = new ArrayList<>();
        for (String p : androidPerms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                belumDiberi.add(p);
            }
        }
        if (!belumDiberi.isEmpty()) {
            ActivityCompat.requestPermissions(this, belumDiberi.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        MenuItem kelolaPin = menu.findItem(R.id.menu_kelola_pin);
        kelolaPin.setVisible(MODE_ADMIN.equals(mode));
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_kelola_pin) {
            startActivity(new Intent(this, AdminActivity.class));
            return true;
        } else if (id == R.id.menu_keluar) {
            keluarKePinScreen();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void keluarKePinScreen() {
        Intent intent = new Intent(this, PinActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }
}
