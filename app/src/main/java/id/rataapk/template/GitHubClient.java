package id.rataapk.template;

import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Panggilan langsung ke GitHub REST API — menggantikan peran server
 * Node.js/Railway. Semua yang dulu dikerjakan server (push website.zip ke
 * repo, trigger workflow_dispatch, cek status run, unduh artifact) sekarang
 * dilakukan langsung dari HP pakai Personal Access Token GitHub.
 *
 * Dijalankan di background thread (bukan main thread) oleh pemanggilnya.
 */
public class GitHubClient {

    private static final String TAG = "RataAPKGitHub";
    private static final String API_BASE = "https://api.github.com";

    private final String token;
    private final String owner;
    private final String repo;
    private final String branch;
    private final String workflowFile;

    public GitHubClient(String token, String owner, String repo, String branch, String workflowFile) {
        this.token = token;
        this.owner = owner;
        this.repo = repo;
        this.branch = branch;
        this.workflowFile = workflowFile;
    }

    /** Dilempar kalau GitHub API menolak request (auth salah, repo tidak ada, dll), berisi pesan siap tampil ke pengguna. */
    public static class GitHubApiException extends Exception {
        public GitHubApiException(String message) {
            super(message);
        }
    }

    /** Cek token+repo valid dengan GET satu endpoint ringan. */
    public void validateAccess() throws IOException, GitHubApiException {
        HttpURLConnection conn = openConnection("GET", "/repos/" + owner + "/" + repo, null);
        int code = conn.getResponseCode();
        if (code == 401) throw new GitHubApiException("Token GitHub tidak valid / sudah kedaluwarsa.");
        if (code == 404) throw new GitHubApiException("Repo " + owner + "/" + repo + " tidak ditemukan (cek nama repo & apakah token punya akses).");
        if (code >= 300) throw new GitHubApiException("GitHub menolak akses (kode " + code + ").");
    }

    /** Push/timpa satu file di repo lewat Contents API. Dipakai untuk upload website.zip. */
    public void pushFile(String pathInRepo, byte[] content, String commitMessage) throws IOException, GitHubApiException {
        String existingSha = getFileSha(pathInRepo);

        JSONObject body = new JSONObject();
        try {
            body.put("message", commitMessage);
            body.put("content", Base64.encodeToString(content, Base64.NO_WRAP));
            body.put("branch", branch);
            if (existingSha != null) body.put("sha", existingSha);
        } catch (Exception e) {
            throw new IOException(e);
        }

        HttpURLConnection conn = openConnection("PUT", "/repos/" + owner + "/" + repo + "/contents/" + pathInRepo, body.toString());
        int code = conn.getResponseCode();
        if (code >= 300) {
            throw new GitHubApiException("Gagal upload " + pathInRepo + " ke repo (kode " + code + "): " + readError(conn));
        }
    }

    private String getFileSha(String pathInRepo) throws IOException {
        HttpURLConnection conn = openConnection("GET",
                "/repos/" + owner + "/" + repo + "/contents/" + pathInRepo + "?ref=" + branch, null);
        int code = conn.getResponseCode();
        if (code == 404) return null; // file belum pernah ada, wajar
        if (code >= 300) return null;
        try {
            JSONObject obj = new JSONObject(readBody(conn));
            return obj.optString("sha", null);
        } catch (Exception e) {
            return null;
        }
    }

    /** Memicu workflow_dispatch. inputs harus cocok dengan `on.workflow_dispatch.inputs` di file yml. */
    public void triggerWorkflow(Map<String, String> inputs) throws IOException, GitHubApiException {
        JSONObject body = new JSONObject();
        JSONObject inputsObj = new JSONObject();
        try {
            for (Map.Entry<String, String> e : inputs.entrySet()) inputsObj.put(e.getKey(), e.getValue());
            body.put("ref", branch);
            body.put("inputs", inputsObj);
        } catch (Exception e) {
            throw new IOException(e);
        }

        HttpURLConnection conn = openConnection("POST",
                "/repos/" + owner + "/" + repo + "/actions/workflows/" + workflowFile + "/dispatches", body.toString());
        int code = conn.getResponseCode();
        if (code >= 300) {
            throw new GitHubApiException("Gagal memicu build (kode " + code + "): " + readError(conn));
        }
    }

    /** Cari run workflow_dispatch terbaru yang dibuat setelah timestamp tertentu (dipanggil berulang sampai ketemu). */
    public Long findRunCreatedAfter(long afterEpochMillis) throws IOException {
        HttpURLConnection conn = openConnection("GET",
                "/repos/" + owner + "/" + repo + "/actions/workflows/" + workflowFile + "/runs?branch=" + branch + "&event=workflow_dispatch&per_page=5",
                null);
        if (conn.getResponseCode() >= 300) return null;
        try {
            JSONObject obj = new JSONObject(readBody(conn));
            JSONArray runs = obj.optJSONArray("workflow_runs");
            if (runs == null) return null;
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.getJSONObject(i);
                long createdAt = parseIso8601(run.getString("created_at"));
                if (createdAt >= afterEpochMillis) {
                    return run.getLong("id");
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "findRunCreatedAfter parse error", e);
        }
        return null;
    }

    public static class RunStatus {
        public String status;     // queued | in_progress | completed
        public String conclusion; // success | failure | cancelled | null
        public String htmlUrl;
    }

    public RunStatus getRunStatus(long runId) throws IOException, GitHubApiException {
        HttpURLConnection conn = openConnection("GET", "/repos/" + owner + "/" + repo + "/actions/runs/" + runId, null);
        if (conn.getResponseCode() >= 300) {
            throw new GitHubApiException("Gagal cek status build (kode " + conn.getResponseCode() + ").");
        }
        try {
            JSONObject obj = new JSONObject(readBody(conn));
            RunStatus rs = new RunStatus();
            rs.status = obj.optString("status");
            rs.conclusion = obj.isNull("conclusion") ? null : obj.optString("conclusion");
            rs.htmlUrl = obj.optString("html_url");
            return rs;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /** Ambil ID artifact pertama (hasil build APK) dari sebuah run. Null kalau belum ada / tidak ketemu. */
    public Long findFirstArtifactId(long runId) throws IOException {
        HttpURLConnection conn = openConnection("GET", "/repos/" + owner + "/" + repo + "/actions/runs/" + runId + "/artifacts", null);
        if (conn.getResponseCode() >= 300) return null;
        try {
            JSONObject obj = new JSONObject(readBody(conn));
            JSONArray artifacts = obj.optJSONArray("artifacts");
            if (artifacts == null || artifacts.length() == 0) return null;
            return artifacts.getJSONObject(0).getLong("id");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Unduh isi artifact (berupa file .zip berisi APK di dalamnya) sebagai byte array.
     * Endpoint GitHub redirect ke blob storage sementara yang TIDAK butuh (dan tidak boleh
     * dikasih) header Authorization, jadi redirect ditangani manual di sini.
     */
    public byte[] downloadArtifactZip(long artifactId) throws IOException, GitHubApiException {
        String path = "/repos/" + owner + "/" + repo + "/actions/artifacts/" + artifactId + "/zip";
        HttpURLConnection conn = (HttpURLConnection) new URL(API_BASE + path).openConnection();
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("GET");

        int code = conn.getResponseCode();
        String location = conn.getHeaderField("Location");
        if (code >= 300 && code < 400 && location != null) {
            HttpURLConnection redirected = (HttpURLConnection) new URL(location).openConnection();
            redirected.setRequestMethod("GET");
            if (redirected.getResponseCode() >= 300) {
                throw new GitHubApiException("Gagal unduh hasil build (redirect gagal, kode " + redirected.getResponseCode() + ").");
            }
            return readBytes(redirected.getInputStream());
        }
        if (code >= 300) {
            throw new GitHubApiException("Gagal unduh hasil build (kode " + code + ").");
        }
        return readBytes(conn.getInputStream());
    }

    // ==== helper HTTP dasar ====

    private HttpURLConnection openConnection(String method, String path, String jsonBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(API_BASE + path).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);

        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
        }
        return conn;
    }

    private String readBody(HttpURLConnection conn) throws IOException {
        InputStream is = conn.getResponseCode() >= 300 ? conn.getErrorStream() : conn.getInputStream();
        if (is == null) return "";
        return new String(readBytes(is), StandardCharsets.UTF_8);
    }

    private String readError(HttpURLConnection conn) {
        try {
            return readBody(conn);
        } catch (IOException e) {
            return "(tidak bisa baca detail error)";
        }
    }

    private byte[] readBytes(InputStream is) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = is.read(chunk)) != -1) buffer.write(chunk, 0, n);
        is.close();
        return buffer.toByteArray();
    }

    private long parseIso8601(String iso) {
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = sdf.parse(iso);
            return d != null ? d.getTime() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
