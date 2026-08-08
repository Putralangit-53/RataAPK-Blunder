package id.rataapk.template;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Dashboard pembuat APK — sepenuhnya native, langsung panggil GitHub REST
 * API (lihat GitHubClient.java). Tidak ada server/Railway di tengah:
 * HP → GitHub Actions → APK.
 *
 * Alur tombol "Build APK":
 * 1. Upload website.zip yang dipilih ke repo (Contents API)
 * 2. Trigger workflow_dispatch dengan input Basic/Display/Fitur/Akses/Menu
 * 3. Poll run terbaru sampai selesai
 * 4. Kalau sukses, unduh artifact (isinya .apk), lalu tawarkan pasang
 */
public class DashboardActivity extends AppCompatActivity {

    private PrefsHelper prefsHelper;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    // form fields
    private EditText etAppLabel, etPackageName, etVersionName, etVersionCode, etSplashDuration;
    private CheckBox cbSplashEnabled, cbPullToRefresh, cbPermCamera, cbPermMic, cbPermLocation, cbPermStorage, cbPermNotif;
    private Spinner spOrientation, spExternalLinks, spBuildType;
    private LinearLayout menuItemsContainer;
    private TextView tvWebsiteTerpilih, tvBuildLog;
    private ProgressBar progressBuild;
    private Button btnBuildApk, btnPasangApk;

    private Uri websiteUri;
    private Uri apkSiapPasang;
    private String apkNamaFile;

    private ActivityResultLauncher<Intent> pickWebsiteLauncher;
    private ActivityResultLauncher<Intent> installPermissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);
        prefsHelper = new PrefsHelper(this);

        Toolbar toolbar = findViewById(R.id.toolbarDashboard);
        setSupportActionBar(toolbar);

        bindViews();
        setupSpinners();
        setupLaunchers();
        muatFormTerakhir();

        findViewById(R.id.btnAddMenuItem).setOnClickListener(v -> tambahBarisMenu("", ""));
        findViewById(R.id.btnPilihWebsite).setOnClickListener(v -> bukaFilePicker());
        btnBuildApk.setOnClickListener(v -> mulaiBuild());
        btnPasangApk.setOnClickListener(v -> pasangApk());

        if (!prefsHelper.isGitHubConfigured()) {
            tanyaPengaturanGitHub(true);
        }
    }

    private void bindViews() {
        etAppLabel = findViewById(R.id.etAppLabel);
        etPackageName = findViewById(R.id.etPackageName);
        etVersionName = findViewById(R.id.etVersionName);
        etVersionCode = findViewById(R.id.etVersionCode);
        etSplashDuration = findViewById(R.id.etSplashDuration);
        cbSplashEnabled = findViewById(R.id.cbSplashEnabled);
        cbPullToRefresh = findViewById(R.id.cbPullToRefresh);
        cbPermCamera = findViewById(R.id.cbPermCamera);
        cbPermMic = findViewById(R.id.cbPermMic);
        cbPermLocation = findViewById(R.id.cbPermLocation);
        cbPermStorage = findViewById(R.id.cbPermStorage);
        cbPermNotif = findViewById(R.id.cbPermNotif);
        spOrientation = findViewById(R.id.spOrientation);
        spExternalLinks = findViewById(R.id.spExternalLinks);
        spBuildType = findViewById(R.id.spBuildType);
        menuItemsContainer = findViewById(R.id.menuItemsContainer);
        tvWebsiteTerpilih = findViewById(R.id.tvWebsiteTerpilih);
        tvBuildLog = findViewById(R.id.tvBuildLog);
        progressBuild = findViewById(R.id.progressBuild);
        btnBuildApk = findViewById(R.id.btnBuildApk);
        btnPasangApk = findViewById(R.id.btnPasangApk);
    }

    private void setupSpinners() {
        spOrientation.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"portrait", "landscape", "sensor"}));
        spExternalLinks.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"inapp", "browser"}));
        spBuildType.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"debug", "release"}));
    }

    private void setupLaunchers() {
        pickWebsiteLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                websiteUri = result.getData().getData();
                tvWebsiteTerpilih.setText(String.valueOf(websiteUri));
            }
        });

        installPermissionLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (apkSiapPasang != null) lanjutPasangApk();
        });
    }

    private void bukaFilePicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        pickWebsiteLauncher.launch(Intent.createChooser(intent, "Pilih file website (.zip)"));
    }

    private void tambahBarisMenu(String label, String url) {
        View row = LayoutInflater.from(this).inflate(R.layout.menu_item_row, menuItemsContainer, false);
        ((EditText) row.findViewById(R.id.etMenuLabel)).setText(label);
        ((EditText) row.findViewById(R.id.etMenuUrl)).setText(url);
        row.findViewById(R.id.btnDeleteMenuItem).setOnClickListener(v -> menuItemsContainer.removeView(row));
        menuItemsContainer.addView(row);
    }

    // ==== Pengaturan GitHub ====

    private void tanyaPengaturanGitHub(boolean wajib) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_github_setup, null);
        EditText etToken = view.findViewById(R.id.etGhToken);
        EditText etOwner = view.findViewById(R.id.etGhOwner);
        EditText etRepo = view.findViewById(R.id.etGhRepo);
        EditText etBranch = view.findViewById(R.id.etGhBranch);
        EditText etWorkflow = view.findViewById(R.id.etGhWorkflow);

        if (prefsHelper.isGitHubConfigured()) {
            etToken.setText(prefsHelper.getGitHubToken());
            etOwner.setText(prefsHelper.getGitHubOwner());
            etRepo.setText(prefsHelper.getGitHubRepo());
            etBranch.setText(prefsHelper.getGitHubBranch());
            etWorkflow.setText(prefsHelper.getGitHubWorkflowFile());
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.gh_setup_judul)
                .setView(view)
                .setCancelable(!wajib)
                .setPositiveButton(R.string.gh_simpan, (d, w) -> {
                    String token = etToken.getText().toString().trim();
                    String owner = etOwner.getText().toString().trim();
                    String repo = etRepo.getText().toString().trim();
                    String branch = etBranch.getText().toString().trim();
                    String workflow = etWorkflow.getText().toString().trim();

                    if (TextUtils.isEmpty(token) || TextUtils.isEmpty(owner) || TextUtils.isEmpty(repo)) {
                        Toast.makeText(this, R.string.gh_kosong, Toast.LENGTH_SHORT).show();
                        if (wajib) finish();
                        return;
                    }
                    prefsHelper.saveGitHubSettings(token, owner, repo, branch, workflow);
                    Toast.makeText(this, R.string.gh_mengecek, Toast.LENGTH_SHORT).show();
                    bg.execute(() -> {
                        try {
                            new GitHubClient(token, owner, repo,
                                    prefsHelper.getGitHubBranch(), prefsHelper.getGitHubWorkflowFile()).validateAccess();
                            runOnUiThread(() -> Toast.makeText(this, "Terhubung ke " + owner + "/" + repo, Toast.LENGTH_SHORT).show());
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this, "Gagal: " + e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    });
                });

        if (!wajib) builder.setNegativeButton(R.string.gh_batal, null);
        builder.show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_dashboard, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.menu_ganti_server) {
            tanyaPengaturanGitHub(false);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ==== Simpan/muat form terakhir (supaya tidak isi ulang tiap buka app) ====

    private void muatFormTerakhir() {
        String json = prefsHelper.getLastFormJson();
        if (json == null) return;
        try {
            JSONObject o = new JSONObject(json);
            etAppLabel.setText(o.optString("appLabel", ""));
            etPackageName.setText(o.optString("packageName", ""));
            etVersionName.setText(o.optString("versionName", "1.0.0"));
            etVersionCode.setText(String.valueOf(o.optInt("versionCode", 1)));
            JSONObject splash = o.optJSONObject("splash");
            cbSplashEnabled.setChecked(splash == null || splash.optBoolean("enabled", true));
            etSplashDuration.setText(String.valueOf(splash == null ? 1200 : splash.optInt("durationMs", 1200)));
            setSpinnerValue(spOrientation, o.optString("orientation", "portrait"));
            cbPullToRefresh.setChecked(o.optBoolean("pullToRefresh", true));
            setSpinnerValue(spExternalLinks, o.optString("externalLinks", "inapp"));

            JSONArray perms = o.optJSONArray("permissions");
            List<String> permList = new ArrayList<>();
            if (perms != null) for (int i = 0; i < perms.length(); i++) permList.add(perms.optString(i));
            cbPermCamera.setChecked(permList.contains("camera"));
            cbPermMic.setChecked(permList.contains("mic"));
            cbPermLocation.setChecked(permList.contains("location"));
            cbPermStorage.setChecked(permList.contains("storage"));
            cbPermNotif.setChecked(permList.contains("notifications"));

            menuItemsContainer.removeAllViews();
            JSONObject menu = o.optJSONObject("menu");
            JSONArray items = menu == null ? null : menu.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.getJSONObject(i);
                    tambahBarisMenu(item.optString("label", ""), item.optString("url", ""));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void setSpinnerValue(Spinner spinner, String value) {
        ArrayAdapter adapter = (ArrayAdapter) spinner.getAdapter();
        int pos = adapter.getPosition(value);
        if (pos >= 0) spinner.setSelection(pos);
    }

    // ==== Kumpulkan config JSON dari form ====

    private JSONObject kumpulkanConfig() throws Exception {
        JSONObject cfg = new JSONObject();
        cfg.put("startUrl", "file:///android_asset/www/index.html");

        JSONObject splash = new JSONObject();
        splash.put("enabled", cbSplashEnabled.isChecked());
        int durasi;
        try {
            durasi = Integer.parseInt(etSplashDuration.getText().toString().trim());
        } catch (Exception e) {
            durasi = 1200;
        }
        splash.put("durationMs", durasi);
        cfg.put("splash", splash);

        cfg.put("orientation", spOrientation.getSelectedItem().toString());
        cfg.put("pullToRefresh", cbPullToRefresh.isChecked());
        cfg.put("externalLinks", spExternalLinks.getSelectedItem().toString());

        JSONArray perms = new JSONArray();
        if (cbPermCamera.isChecked()) perms.put("camera");
        if (cbPermMic.isChecked()) perms.put("mic");
        if (cbPermLocation.isChecked()) perms.put("location");
        if (cbPermStorage.isChecked()) perms.put("storage");
        if (cbPermNotif.isChecked()) perms.put("notifications");
        cfg.put("permissions", perms);

        JSONArray items = new JSONArray();
        for (int i = 0; i < menuItemsContainer.getChildCount(); i++) {
            View row = menuItemsContainer.getChildAt(i);
            String label = ((EditText) row.findViewById(R.id.etMenuLabel)).getText().toString().trim();
            String url = ((EditText) row.findViewById(R.id.etMenuUrl)).getText().toString().trim();
            if (!label.isEmpty() && !url.isEmpty()) {
                JSONObject item = new JSONObject();
                item.put("label", label);
                item.put("url", url);
                items.put(item);
            }
        }
        JSONObject menuObj = new JSONObject();
        menuObj.put("items", items);
        cfg.put("menu", menuObj);

        return cfg;
    }

    private void simpanFormTerakhir(JSONObject cfg) {
        try {
            JSONObject full = new JSONObject(cfg.toString());
            full.put("appLabel", etAppLabel.getText().toString().trim());
            full.put("packageName", etPackageName.getText().toString().trim());
            full.put("versionName", etVersionName.getText().toString().trim());
            full.put("versionCode", parseIntSafe(etVersionCode.getText().toString().trim(), 1));
            prefsHelper.setLastFormJson(full.toString());
        } catch (Exception ignored) {
        }
    }

    private int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    // ==== Proses Build ====

    private void mulaiBuild() {
        String appLabel = etAppLabel.getText().toString().trim();
        String packageName = etPackageName.getText().toString().trim();
        if (TextUtils.isEmpty(appLabel) || TextUtils.isEmpty(packageName)) {
            Toast.makeText(this, R.string.log_validasi_gagal, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!prefsHelper.isGitHubConfigured()) {
            tanyaPengaturanGitHub(true);
            return;
        }

        btnBuildApk.setEnabled(false);
        btnPasangApk.setVisibility(View.GONE);
        progressBuild.setVisibility(View.VISIBLE);
        tvBuildLog.setVisibility(View.VISIBLE);
        tvBuildLog.setText("");

        bg.execute(() -> {
            try {
                JSONObject cfg = kumpulkanConfig();
                simpanFormTerakhir(cfg);
                String configBase64 = android.util.Base64.encodeToString(
                        cfg.toString().getBytes("UTF-8"), android.util.Base64.NO_WRAP);

                GitHubClient client = new GitHubClient(
                        prefsHelper.getGitHubToken(), prefsHelper.getGitHubOwner(), prefsHelper.getGitHubRepo(),
                        prefsHelper.getGitHubBranch(), prefsHelper.getGitHubWorkflowFile());

                if (websiteUri != null) {
                    log(getString(R.string.log_upload_website));
                    byte[] zipBytes = bacaUri(websiteUri);
                    client.pushFile("incoming/website.zip", zipBytes, "Update website via RataAPK app");
                }

                log(getString(R.string.log_memicu_build));
                Map<String, String> inputs = new HashMap<>();
                inputs.put("app_label", appLabel);
                inputs.put("package_name", packageName);
                inputs.put("version_name", etVersionName.getText().toString().trim());
                inputs.put("version_code", etVersionCode.getText().toString().trim());
                inputs.put("config_json", configBase64);
                inputs.put("build_type", spBuildType.getSelectedItem().toString());

                long beforeTrigger = System.currentTimeMillis() - 5000; // beri toleransi selisih jam
                client.triggerWorkflow(inputs);

                log(getString(R.string.log_menunggu_run));
                Long runId = null;
                for (int i = 0; i < 10 && runId == null; i++) {
                    Thread.sleep(1500);
                    runId = client.findRunCreatedAfter(beforeTrigger);
                }
                if (runId == null) {
                    log(getString(R.string.log_run_tidak_ketemu));
                    selesaiBuild();
                    return;
                }

                GitHubClient.RunStatus status;
                String lastStatus = "";
                while (true) {
                    Thread.sleep(5000);
                    status = client.getRunStatus(runId);
                    if (!status.status.equals(lastStatus)) {
                        lastStatus = status.status;
                        if ("queued".equals(lastStatus)) log(getString(R.string.log_status_queued));
                        else if ("in_progress".equals(lastStatus)) log(getString(R.string.log_status_progress));
                    }
                    if ("completed".equals(status.status)) break;
                }

                if (!"success".equals(status.conclusion)) {
                    log(getString(R.string.log_gagal, status.htmlUrl));
                    selesaiBuild();
                    return;
                }

                log(getString(R.string.log_sukses));
                Long artifactId = client.findFirstArtifactId(runId);
                if (artifactId == null) {
                    log("Build sukses tapi artifact tidak ketemu. Cek: " + status.htmlUrl);
                    selesaiBuild();
                    return;
                }
                byte[] artifactZip = client.downloadArtifactZip(artifactId);
                byte[] apkBytes = cariBytesApkDalamZip(artifactZip);
                if (apkBytes == null) {
                    log("Artifact terunduh tapi file .apk tidak ketemu di dalamnya.");
                    selesaiBuild();
                    return;
                }

                apkNamaFile = buatNamaFileApk(appLabel, etVersionName.getText().toString().trim());
                Uri savedUri = simpanApkKeDownloads(apkBytes, apkNamaFile);
                if (savedUri == null) {
                    log("Build sukses tapi gagal menyimpan APK ke penyimpanan HP.");
                    selesaiBuild();
                    return;
                }

                apkSiapPasang = savedUri;
                log(getString(R.string.log_apk_siap));
                log("📁 Tersimpan di folder Downloads: " + apkNamaFile);
                runOnUiThread(() -> btnPasangApk.setVisibility(View.VISIBLE));
                selesaiBuild();

            } catch (Exception e) {
                log(getString(R.string.log_error, e.getMessage()));
                selesaiBuild();
            }
        });
    }

    private void selesaiBuild() {
        runOnUiThread(() -> {
            btnBuildApk.setEnabled(true);
            progressBuild.setVisibility(View.GONE);
        });
    }

    private void log(String pesan) {
        runOnUiThread(() -> tvBuildLog.append(pesan + "\n"));
    }

    private byte[] bacaUri(Uri uri) throws IOException {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new IOException("Tidak bisa membaca file yang dipilih.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) out.write(buf, 0, n);
        is.close();
        return out.toByteArray();
    }

    /** Nama file unik per build, supaya tidak saling timpa: RataAPK-<nama>-<versi>-<waktu>.apk */
    private String buatNamaFileApk(String appLabel, String versionName) {
        String aman = appLabel.replaceAll("[^a-zA-Z0-9]+", "-");
        String versi = versionName.isEmpty() ? "1.0.0" : versionName.replaceAll("[^a-zA-Z0-9.]+", "");
        String waktu = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
        return "RataAPK-" + aman + "-" + versi + "-" + waktu + ".apk";
    }

    /** Artifact GitHub Actions berupa zip (bisa ada subfolder). Cari & baca file .apk pertama di dalamnya sebagai bytes. */
    private byte[] cariBytesApkDalamZip(byte[] zipBytes) throws IOException {
        ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(zipBytes));
        ZipEntry entry;
        byte[] result = null;
        while ((entry = zis.getNextEntry()) != null) {
            if (!entry.isDirectory() && entry.getName().toLowerCase().endsWith(".apk")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zis.read(buf)) != -1) out.write(buf, 0, n);
                result = out.toByteArray();
                break;
            }
        }
        zis.close();
        return result;
    }

    /**
     * Simpan APK ke folder Downloads PUBLIK (bukan folder privat app) supaya:
     * 1. Gampang ditemukan lewat File Manager / app Files biasa
     * 2. Tetap ada meski app RataAPK di-uninstall
     * Android 10+ pakai MediaStore (tidak butuh izin khusus). Android lama pakai
     * penulisan file langsung ke folder Downloads (butuh izin penyimpanan).
     */
    private Uri simpanApkKeDownloads(byte[] apkBytes, String namaFile) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, namaFile);
            values.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
            values.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            Uri itemUri = getContentResolver().insert(collection, values);
            if (itemUri == null) return null;

            try (java.io.OutputStream os = getContentResolver().openOutputStream(itemUri)) {
                if (os == null) return null;
                os.write(apkBytes);
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(itemUri, values, null, null);
            return itemUri;
        } else {
            File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!downloadsDir.exists()) downloadsDir.mkdirs();
            File outFile = new File(downloadsDir, namaFile);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(apkBytes);
            } catch (IOException e) {
                // Kemungkinan izin penyimpanan belum diberikan di Android lama —
                // fallback ke folder privat app supaya build tidak hilang percuma.
                File fallbackDir = new File(getExternalFilesDir(null), "builds");
                if (!fallbackDir.exists()) fallbackDir.mkdirs();
                outFile = new File(fallbackDir, namaFile);
                try (FileOutputStream fos2 = new FileOutputStream(outFile)) {
                    fos2.write(apkBytes);
                }
                log("⚠️ Tidak bisa simpan ke Downloads publik (izin penyimpanan), disimpan ke folder app saja.");
            }
            return FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", outFile);
        }
    }

    // ==== Pasang APK hasil build ====

    private void pasangApk() {
        if (apkSiapPasang == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.dashboard_izin_install_judul)
                    .setMessage(R.string.dashboard_izin_install_pesan)
                    .setPositiveButton("Buka Pengaturan", (d, w) -> {
                        Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        installPermissionLauncher.launch(intent);
                    })
                    .setNegativeButton(R.string.gh_batal, null)
                    .show();
            return;
        }
        lanjutPasangApk();
    }

    private void lanjutPasangApk() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkSiapPasang, "application/vnd.android.package-archive");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }
}
