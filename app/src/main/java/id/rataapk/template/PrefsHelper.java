package id.rataapk.template;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Mengelola penyimpanan & validasi PIN.
 *
 * - PIN Admin bersifat TETAP (hardcode) = 987871. Tidak disimpan di
 *   SharedPreferences, tidak bisa dihapus/diubah dari dalam aplikasi.
 * - PIN Pengguna bersifat DINAMIS: ditambah/dihapus oleh Admin lewat
 *   AdminActivity, disimpan lokal di perangkat lewat SharedPreferences.
 *
 * Catatan: karena ini aplikasi WebView single-APK tanpa server backend
 * untuk otentikasi, daftar PIN pengguna ini tersimpan per perangkat
 * (device), bukan terpusat. Admin perlu login di tiap perangkat yang mau
 * didaftarkan PIN-nya, atau tambahkan PIN default sebelum build APK
 * dibagikan ke pengguna.
 */
public class PrefsHelper {

    /** PIN khusus admin. Ganti nilai ini kalau Anda mau PIN admin lain. */
    public static final String ADMIN_PIN = "987871";

    private static final String PREFS_NAME = "rataapk_prefs";
    private static final String KEY_USER_PINS = "user_pins";
    private static final String KEY_GH_TOKEN = "gh_token";
    private static final String KEY_GH_OWNER = "gh_owner";
    private static final String KEY_GH_REPO = "gh_repo";
    private static final String KEY_GH_BRANCH = "gh_branch";
    private static final String KEY_GH_WORKFLOW = "gh_workflow_file";
    private static final String KEY_LAST_FORM = "last_builder_form";

    private final SharedPreferences prefs;

    public PrefsHelper(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // === Pengaturan GitHub (dipakai buat panggil API langsung, tanpa server perantara) ===

    public boolean isGitHubConfigured() {
        return !TextUtilsEmpty(getGitHubToken()) && !TextUtilsEmpty(getGitHubOwner()) && !TextUtilsEmpty(getGitHubRepo());
    }

    private boolean TextUtilsEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }

    public String getGitHubToken() {
        return prefs.getString(KEY_GH_TOKEN, "");
    }

    public String getGitHubOwner() {
        return prefs.getString(KEY_GH_OWNER, "");
    }

    public String getGitHubRepo() {
        return prefs.getString(KEY_GH_REPO, "");
    }

    public String getGitHubBranch() {
        return prefs.getString(KEY_GH_BRANCH, "main");
    }

    public String getGitHubWorkflowFile() {
        return prefs.getString(KEY_GH_WORKFLOW, "build-apk-template.yml");
    }

    public void saveGitHubSettings(String token, String owner, String repo, String branch, String workflowFile) {
        prefs.edit()
                .putString(KEY_GH_TOKEN, token)
                .putString(KEY_GH_OWNER, owner)
                .putString(KEY_GH_REPO, repo)
                .putString(KEY_GH_BRANCH, TextUtilsEmpty(branch) ? "main" : branch)
                .putString(KEY_GH_WORKFLOW, TextUtilsEmpty(workflowFile) ? "build-apk-template.yml" : workflowFile)
                .apply();
    }

    // === Form terakhir (supaya tidak perlu isi ulang tiap buka app) ===

    public String getLastFormJson() {
        return prefs.getString(KEY_LAST_FORM, null);
    }

    public void setLastFormJson(String json) {
        prefs.edit().putString(KEY_LAST_FORM, json).apply();
    }

    public boolean isAdminPin(String pin) {
        return ADMIN_PIN.equals(pin);
    }

    public boolean isValidUserPin(String pin) {
        return getUserPins().contains(pin);
    }

    /** Mengembalikan salinan terurut dari daftar PIN pengguna yang aktif. */
    public Set<String> getUserPins() {
        Set<String> stored = prefs.getStringSet(KEY_USER_PINS, new HashSet<>());
        return new TreeSet<>(stored);
    }

    /**
     * Menambah PIN pengguna baru.
     *
     * @return true kalau berhasil ditambah, false kalau PIN sudah ada
     *         atau sama dengan PIN admin.
     */
    public boolean addUserPin(String pin) {
        if (isAdminPin(pin)) return false;
        Set<String> current = new HashSet<>(prefs.getStringSet(KEY_USER_PINS, new HashSet<>()));
        if (current.contains(pin)) return false;
        current.add(pin);
        prefs.edit().putStringSet(KEY_USER_PINS, current).apply();
        return true;
    }

    public void removeUserPin(String pin) {
        Set<String> current = new HashSet<>(prefs.getStringSet(KEY_USER_PINS, new HashSet<>()));
        current.remove(pin);
        prefs.edit().putStringSet(KEY_USER_PINS, current).apply();
    }
}
