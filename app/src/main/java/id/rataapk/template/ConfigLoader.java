package id.rataapk.template;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Membaca app/src/main/assets/www/rataapk-config.json (ditulis otomatis oleh
 * workflow GitHub Actions dari input dashboard) dan menyediakan nilai
 * konfigurasi yang dipakai activity-activity lain. Dibaca sekali lalu
 * di-cache di memori (aman dipanggil berulang kali).
 *
 * Skema JSON yang didukung (semua field opsional, ada fallback):
 * {
 *   "startUrl": "file:///android_asset/www/index.html",
 *   "splash": { "enabled": true, "durationMs": 1200 },
 *   "orientation": "portrait" | "landscape" | "sensor",
 *   "pullToRefresh": true,
 *   "externalLinks": "inapp" | "browser",
 *   "permissions": ["camera", "mic", "location", "storage", "notifications"],
 *   "menu": { "items": [ { "label": "Beranda", "url": "..." }, ... ] }
 * }
 */
public class ConfigLoader {

    private static final String TAG = "RataAPKConfig";
    private static final String ASSET_PATH = "www/rataapk-config.json";

    private static JSONObject cached;

    public static synchronized JSONObject get(Context context) {
        if (cached != null) return cached;
        cached = load(context);
        return cached;
    }

    private static JSONObject load(Context context) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(ASSET_PATH), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            Log.w(TAG, "rataapk-config.json tidak ditemukan/rusak, pakai default.", e);
            return new JSONObject();
        }
    }

    public static String startUrl(Context context) {
        return get(context).optString("startUrl", "file:///android_asset/www/index.html");
    }

    public static boolean splashEnabled(Context context) {
        JSONObject splash = get(context).optJSONObject("splash");
        return splash == null || splash.optBoolean("enabled", true);
    }

    public static int splashDurationMs(Context context) {
        JSONObject splash = get(context).optJSONObject("splash");
        int ms = splash == null ? 1200 : splash.optInt("durationMs", 1200);
        // batas wajar supaya splash tidak dipakai buat nyembunyiin app terlalu lama
        if (ms < 300) ms = 300;
        if (ms > 5000) ms = 5000;
        return ms;
    }

    public static String orientation(Context context) {
        return get(context).optString("orientation", "portrait");
    }

    public static boolean pullToRefresh(Context context) {
        return get(context).optBoolean("pullToRefresh", true);
    }

    /** "inapp" (default, tetap di WebView) atau "browser" (link luar domain dibuka di browser HP). */
    public static String externalLinksMode(Context context) {
        return get(context).optString("externalLinks", "inapp");
    }

    public static List<String> permissions(Context context) {
        List<String> result = new ArrayList<>();
        JSONArray arr = get(context).optJSONArray("permissions");
        if (arr == null) return result;
        for (int i = 0; i < arr.length(); i++) {
            result.add(arr.optString(i));
        }
        return result;
    }

    /** Daftar {label,url} untuk menu navigasi samping. Kosong kalau tidak dikonfigurasi. */
    public static List<String[]> menuItems(Context context) {
        List<String[]> result = new ArrayList<>();
        JSONObject menu = get(context).optJSONObject("menu");
        if (menu == null) return result;
        JSONArray items = menu.optJSONArray("items");
        if (items == null) return result;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String label = item.optString("label", "");
            String url = item.optString("url", "");
            if (!label.isEmpty() && !url.isEmpty()) {
                result.add(new String[]{label, url});
            }
        }
        return result;
    }
}
