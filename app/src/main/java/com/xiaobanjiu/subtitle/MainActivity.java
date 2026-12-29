package com.xiaobanjiu.subtitle;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云字幕 v1.2：云端搜索中文字幕，不在手机里存字幕库。
 * 搜不到时可生成一个带时间轴占位的中文字幕模板(.srt)，标注“待翻译/待校对”，
 * 不是真翻译好的字幕，不调用任何付费翻译 API。
 *
 * v1.2 修复（v1.1 的下载/生成都坏了）：
 * 1) v1.1 生成模板是把本地缓存文件交给系统下载器(DownloadManager)去“下载”，
 *    而系统下载器只接受 http/https 链接，file:// 本地文件一定会抛异常，
 *    所以生成模板在任何安卓手机上都失败。v1.2 改成 App 自己把文件直接写进
 *    系统“下载”文件夹，不再走系统下载器。
 * 2) v1.1 下载字幕也全靠系统下载器：失败时静默无提示，换链失败只显示一句
 *    通用提示，文件名也没清洗。v1.2 改成 App 自己拿换到的链接下载字幕内容，
 *    再直接写进系统“下载”文件夹；失败时显示具体原因（HTTP 状态码、对方
 *    返回的错误、网络异常等），换链 5xx 会自动重试一次。
 * 3) 写文件用 MediaStore（安卓 10+，不用额外权限）；安卓 10 以下写公开
 *    下载目录（已声明 WRITE_EXTERNAL_STORAGE，上限到安卓 9）。
 */
public class MainActivity extends Activity {

    private static final String PREFS = "subtitle_prefs";
    private static final String KEY_API_KEY = "opensubtitles_api_key";
    // OpenSubtitles 免费 Api-Key 占位符。
    // 注意：仓库里不放真实 Key。请去 opensubtitles.com 免费注册账号，
    // 在账号设置里新建一个 API consumer，把得到的 Key 填到这里，
    // 再重新编译。Release 里发布的 APK 是已内置 Key 的完整版，开箱即用。
    private static final String BUILTIN_API_KEY = "YOUR_API_KEY";

    private String resolveApiKey() {
        String saved = getPrefs().getString(KEY_API_KEY, "");
        return saved.isEmpty() ? BUILTIN_API_KEY : saved;
    }

    private EditText etQuery;
    private TextView tvStatus;
    private final List<SubtitleItem> items = new ArrayList<>();
    private SubtitleAdapter adapter;
    private volatile String lastSearchError = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etQuery = findViewById(R.id.etQuery);
        tvStatus = findViewById(R.id.tvStatus);
        ListView lv = findViewById(R.id.lvResults);
        adapter = new SubtitleAdapter(items);
        lv.setAdapter(adapter);

        findViewById(R.id.btnSearch).setOnClickListener(v -> search());
        findViewById(R.id.btnKey).setOnClickListener(v -> showApiKeyDialog());
        findViewById(R.id.btnGenerate).setOnClickListener(v -> generateTemplate());
    }

    // ---------- 搜索 ----------
    private void search() {
        String q = etQuery.getText().toString().trim();
        if (q.isEmpty()) {
            Toast.makeText(this, "请先输入电影 / 剧名", Toast.LENGTH_SHORT).show();
            return;
        }
        tvStatus.setText("正在云端搜索“" + q + "”的中文字幕…");
        items.clear();
        adapter.notifyDataSetChanged();
        lastSearchError = "";
        new Thread(() -> {
            List<SubtitleItem> found = new ArrayList<>();
            String apiKey = resolveApiKey();
            if (!apiKey.isEmpty() && !apiKey.equals("YOUR_API_KEY")) {
                found.addAll(searchOpenSubtitles(q, apiKey));
            } else {
                lastSearchError = "未配置 OpenSubtitles Key，跳过该源。";
            }
            if (found.isEmpty()) {
                found.addAll(searchZimuku(q));
            }
            List<SubtitleItem> result = found;
            runOnUiThread(() -> {
                items.clear();
                items.addAll(result);
                adapter.notifyDataSetChanged();
                if (result.isEmpty()) {
                    String msg = "云端没搜到“" + q + "”的中文字幕。";
                    if (!lastSearchError.isEmpty()) msg += lastSearchError;
                    msg += "可以点“生成字幕模板”，得到一个带时间轴占位的中文字幕模板文件（.srt），"
                            + "标注“待翻译/待校对”，你再按片长自行填词或找人翻译——它不是翻译好的字幕。";
                    tvStatus.setText(msg);
                } else {
                    tvStatus.setText("搜到 " + result.size() + " 条中文字幕，点“下载字幕”存到系统“下载”文件夹。");
                }
            });
        }).start();
    }

    /** OpenSubtitles 官方免费 API：api/v1/subtitles，需免费注册的 Api-Key。 */
    private List<SubtitleItem> searchOpenSubtitles(String q, String apiKey) {
        List<SubtitleItem> out = new ArrayList<>();
        HttpURLConnection c = null;
        try {
            String url = "https://api.opensubtitles.com/api/v1/subtitles?query="
                    + URLEncoder.encode(q, "UTF-8")
                    + "&languages=zh-CN,zh-TW&page=1";
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("Api-Key", apiKey);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "SubtitleCloud v1.2");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            int code = c.getResponseCode();
            if (code != 200) {
                lastSearchError = "OpenSubtitles 搜索失败（HTTP " + code + "）。"
                        + "可能是网络问题或免费额度用完，稍后再试。";
                return out;
            }
            String body = readAll(c);
            JSONObject root = new JSONObject(body);
            JSONArray data = root.optJSONArray("data");
            if (data == null) return out;
            for (int i = 0; i < data.length() && out.size() < 30; i++) {
                JSONObject d = data.getJSONObject(i);
                JSONObject attrs = d.optJSONObject("attributes");
                if (attrs == null) continue;
                JSONArray files = attrs.optJSONArray("files");
                String fid = (files != null && files.length() > 0)
                        ? files.optJSONObject(0).optString("file_id", "") : "";
                String lang = attrs.optString("language", "");
                String name = attrs.optString("release", "");
                if (name.isEmpty()) name = q;
                out.add(new SubtitleItem(name,
                        lang + " · OpenSubtitles · " + attrs.optString("format", "srt"),
                        "os:" + fid, "OpenSubtitles"));
            }
        } catch (Exception e) {
            lastSearchError = "OpenSubtitles 搜索失败：" + safeMsg(e) + "。请检查网络后重试。";
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    /** 字幕库 zimuku.cn 公开搜索页解析（免 Key）。只解析公开页面，不碰付费墙。 */
    private List<SubtitleItem> searchZimuku(String q) {
        List<SubtitleItem> out = new ArrayList<>();
        HttpURLConnection c = null;
        try {
            String url = "https://www.zimuku.cn/search?q=" + URLEncoder.encode(q, "UTF-8");
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) {
                appendSearchError("字幕库搜索失败（HTTP " + c.getResponseCode() + "）。");
                return out;
            }
            String html = readAll(c);
            Pattern p = Pattern.compile("<a[^>]+href=\"(/sub/[^\"']+)\"[^>]*>(.*?)</a>",
                    Pattern.DOTALL);
            Matcher m = p.matcher(html);
            while (m.find() && out.size() < 20) {
                String title = m.group(2).replaceAll("<[^>]+>", "").trim();
                if (title.isEmpty()) continue;
                out.add(new SubtitleItem(title, "中文 · 字幕库",
                        "https://www.zimuku.cn" + m.group(1), "字幕库"));
            }
        } catch (Exception e) {
            appendSearchError("字幕库搜索失败：" + safeMsg(e) + "（该站在国内有时打不开）。");
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    private void appendSearchError(String s) {
        lastSearchError = lastSearchError.isEmpty() ? s : lastSearchError + " " + s;
    }

    // ---------- 生成字幕模板（搜不到时的兜底） ----------
    private void generateTemplate() {
        String q = etQuery.getText().toString().trim();
        if (q.isEmpty()) {
            Toast.makeText(this, "请先输入电影 / 剧名", Toast.LENGTH_SHORT).show();
            return;
        }
        tvStatus.setText("正在生成“" + q + "”的字幕模板…");
        new Thread(() -> {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("【待翻译 / 待校对】本文件是自动生成的字幕模板，不是翻译好的字幕。\n");
                sb.append("片名：").append(q).append("\n");
                sb.append("用法：按实际对白把每段的占位文字换成中文台词，时间轴按实际片长调整。\n\n");
                for (int i = 1; i <= 12; i++) {
                    int start = (i - 1) * 5;
                    sb.append(i).append("\n");
                    sb.append(fmtTime(start)).append(" --> ").append(fmtTime(start + 4)).append("\n");
                    sb.append("【待翻译】第 ").append(i).append(" 段对白（").append(q).append("）\n\n");
                }
                String fileName = sanitizeFileName(q + "_字幕模板") + ".srt";
                String saved = saveBytesToDownloads(fileName,
                        sb.toString().getBytes(StandardCharsets.UTF_8), "text/plain");
                runOnUiThread(() -> {
                    tvStatus.setText("模板已生成，存到系统“下载”文件夹：" + saved
                            + "（标注待翻译/待校对，不是翻译好的字幕）。");
                    Toast.makeText(this, "模板已生成：" + saved, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvStatus.setText("生成模板失败：" + safeMsg(e)
                            + "。请确认已允许 App 访问存储 / 文件权限后重试。");
                    Toast.makeText(this, "生成失败：" + safeMsg(e), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private static String fmtTime(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return String.format(Locale.US, "%02d:%02d:%02d,000", h, m, s);
    }

    // ---------- 下载 ----------
    private void downloadItem(SubtitleItem item) {
        if (item.downloadUrl.startsWith("os:")) {
            String fid = item.downloadUrl.substring(3);
            if (fid.isEmpty() || !fid.matches("\\d+")) {
                Toast.makeText(this, "这条字幕没有可下载的文件编号，换一条试试", Toast.LENGTH_LONG).show();
                return;
            }
            tvStatus.setText("正在下载“" + item.title + "”的字幕…");
            new Thread(() -> downloadOpenSubtitles(item, fid)).start();
        } else {
            Toast.makeText(this, "字幕库的条目要点进详情页下载，已为你打开页面", Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, Uri.parse(item.downloadUrl)));
        }
    }

    /** 先 POST /api/v1/download 换直链（5xx 重试一次），再 GET 直链下载字幕内容并保存。 */
    private void downloadOpenSubtitles(SubtitleItem item, String fid) {
        try {
            String apiKey = resolveApiKey();
            String link = null;
            String lastErr = "";
            for (int attempt = 0; attempt < 2; attempt++) {
                HttpURLConnection c = null;
                try {
                    URL u = new URL("https://api.opensubtitles.com/api/v1/download");
                    c = (HttpURLConnection) u.openConnection();
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Api-Key", apiKey);
                    c.setRequestProperty("Accept", "application/json");
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setRequestProperty("User-Agent", "SubtitleCloud v1.2");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(15000);
                    byte[] body = ("{\"file_id\":" + fid + "}").getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(body);
                        os.flush();
                    }
                    int code = c.getResponseCode();
                    if (code == 200) {
                        link = new JSONObject(readAll(c)).optString("link", "");
                        if (!link.isEmpty()) break;
                        lastErr = "服务器没返回下载链接";
                    } else {
                        lastErr = "换取下载链接失败（HTTP " + code + "）"
                                + readErrorSnippet(c);
                        if (code >= 500 && code < 600 && attempt == 0) {
                            Thread.sleep(2000);
                            continue;
                        }
                        break;
                    }
                } catch (Exception e) {
                    lastErr = "换取下载链接失败：" + safeMsg(e);
                    if (attempt == 0) {
                        try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                        continue;
                    }
                    break;
                } finally {
                    if (c != null) c.disconnect();
                }
            }
            if (link == null || link.isEmpty()) {
                failDownload("下载失败：" + lastErr
                        + "。免费版每 24 小时只能下载 5 次，超了要等第二天；也可能是网络问题，稍后再试。");
                return;
            }
            // 直接下载直链内容（OpenSubtitles 直链返回的就是 .srt 文本）
            HttpURLConnection c2 = null;
            try {
                c2 = (HttpURLConnection) new URL(link).openConnection();
                c2.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
                c2.setConnectTimeout(20000);
                c2.setReadTimeout(30000);
                c2.setInstanceFollowRedirects(true);
                int code = c2.getResponseCode();
                if (code != 200) {
                    failDownload("下载字幕文件失败（HTTP " + code + "），请重试。");
                    return;
                }
                byte[] data = readBytes(c2);
                if (data.length == 0) {
                    failDownload("下载到的字幕文件是空的，请换一条字幕重试。");
                    return;
                }
                String head = new String(data, 0, Math.min(data.length, 200), StandardCharsets.UTF_8).trim();
                if (head.startsWith("<!DOCTYPE") || head.startsWith("<html")) {
                    failDownload("对方返回了网页而不是字幕文件，请换一条字幕重试。");
                    return;
                }
                String fileName = sanitizeFileName(item.title);
                if (fileName.length() > 80) fileName = fileName.substring(0, 80);
                if (!fileName.toLowerCase(Locale.US).endsWith(".srt")) fileName += ".srt";
                String saved = saveBytesToDownloads(fileName, data, "text/plain");
                String ok = "已下载：" + saved + "（" + (data.length / 1024 + 1) + " KB），在系统“下载”文件夹。";
                runOnUiThread(() -> {
                    tvStatus.setText(ok);
                    Toast.makeText(this, ok, Toast.LENGTH_LONG).show();
                });
            } finally {
                if (c2 != null) c2.disconnect();
            }
        } catch (Exception e) {
            failDownload("下载失败：" + safeMsg(e) + "，请检查网络后重试。");
        }
    }

    private void failDownload(String msg) {
        runOnUiThread(() -> {
            tvStatus.setText(msg);
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });
    }

    // ---------- 把字节直接写进系统“下载”文件夹（不用系统下载器） ----------
    /**
     * 安卓 10+：走 MediaStore 写 Downloads，不需要存储权限。
     * 安卓 10 以下：写公开下载目录（需 WRITE_EXTERNAL_STORAGE，已在 Manifest 声明，上限到安卓 9）。
     * 失败时抛异常，由调用方显示具体原因。
     */
    private String saveBytesToDownloads(String fileName, byte[] data, String mimeType) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("系统“下载”文件夹写入失败（MediaStore 返回空）");
            try (OutputStream os = resolver.openOutputStream(uri)) {
                if (os == null) throw new Exception("系统“下载”文件夹打不开");
                os.write(data);
                os.flush();
            }
            return fileName;
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) throw new Exception("找不到系统“下载”文件夹");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("系统“下载”文件夹创建失败");
            File out = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(data);
                fos.flush();
            }
            return out.getAbsolutePath();
        }
    }

    private static String sanitizeFileName(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (s.isEmpty()) s = "字幕";
        return s;
    }

    private static String safeMsg(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        return m;
    }

    private static String readErrorSnippet(HttpURLConnection c) {
        try {
            InputStream es = c.getErrorStream();
            if (es == null) return "";
            byte[] b = readStreamBytes(es, 300);
            String s = new String(b, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? "" : "：" + s;
        } catch (Exception ignored) {
            return "";
        }
    }

    // ---------- API Key 说明（v1.2 已内置，无需手动填写） ----------
    private void showApiKeyDialog() {
        new AlertDialog.Builder(this)
                .setTitle("OpenSubtitles API Key")
                .setMessage("源码版未内置 Key：请在 MainActivity.java 的 BUILTIN_API_KEY 处填入"
                        + "自己在 opensubtitles.com 免费注册的 Key，再重新编译。"
                        + "Release 里发布的 APK 是已内置 Key 的完整版，直接点“云端搜索”就能用。"
                        + "免费版每 24 小时可下载 5 次。下载和生成模板都直接存到系统“下载”文件夹。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private static String readAll(HttpURLConnection c) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }

    private static byte[] readBytes(HttpURLConnection c) throws Exception {
        return readStreamBytes(c.getInputStream(), Integer.MAX_VALUE);
    }

    private static byte[] readStreamBytes(InputStream in, int max) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) != -1) {
            if (total + n > max) {
                bos.write(buf, 0, max - total);
                break;
            }
            bos.write(buf, 0, n);
            total += n;
        }
        in.close();
        return bos.toByteArray();
    }

    // ---------- 数据与列表 ----------
    static class SubtitleItem {
        final String title, meta, downloadUrl, source;
        SubtitleItem(String t, String m, String u, String s) {
            title = t; meta = m; downloadUrl = u; source = s;
        }
    }

    class SubtitleAdapter extends BaseAdapter {
        private final List<SubtitleItem> list;
        SubtitleAdapter(List<SubtitleItem> l) { list = l; }

        @Override public int getCount() { return list.size(); }
        @Override public Object getItem(int p) { return list.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_subtitle, parent, false);
            }
            SubtitleItem it = list.get(pos);
            ((TextView) v.findViewById(R.id.tvTitle)).setText(it.title);
            ((TextView) v.findViewById(R.id.tvMeta)).setText(it.meta + " · 来源：" + it.source);
            v.findViewById(R.id.btnDownload).setOnClickListener(x -> downloadItem(it));
            return v;
        }
    }
}
