package com.xiaobanjiu.subtitle;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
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
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云字幕：云端搜索中文字幕，不在手机里存字幕库。
 * 搜不到时可生成一个带时间轴占位的中文字幕模板(.srt)，标注“待翻译/待校对”，
 * 不是真翻译好的字幕，不调用任何付费翻译 API。
 */
public class MainActivity extends Activity {

    private static final String PREFS = "subtitle_prefs";
    private static final String KEY_API_KEY = "opensubtitles_api_key";
    // OpenSubtitles 免费 Api-Key 占位符。
    // 注意：公开仓库里不放真实 Key。请去 opensubtitles.com 免费注册账号，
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
        new Thread(() -> {
            List<SubtitleItem> found = new ArrayList<>();
            String apiKey = resolveApiKey();
            if (!apiKey.isEmpty()) {
                found.addAll(searchOpenSubtitles(q, apiKey));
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
                    tvStatus.setText("云端没搜到“" + q + "”的中文字幕。可以点“生成字幕模板”，"
                            + "得到一个带时间轴占位的中文字幕模板文件（.srt），标注“待翻译/待校对”，"
                            + "你再按片长自行填词或找人翻译——它不是翻译好的字幕。");
                } else {
                    tvStatus.setText("搜到 " + result.size() + " 条中文字幕，点“下载字幕”存到系统“下载”文件夹。");
                }
            });
        }).start();
    }

    /** OpenSubtitles 官方免费 API：api/v1/subtitles，需免费注册的 Api-Key。 */
    private List<SubtitleItem> searchOpenSubtitles(String q, String apiKey) {
        List<SubtitleItem> out = new ArrayList<>();
        try {
            String url = "https://api.opensubtitles.com/api/v1/subtitles?query="
                    + URLEncoder.encode(q, "UTF-8")
                    + "&languages=zh-CN,zh-TW&page=1";
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("Api-Key", apiKey);
            c.setRequestProperty("User-Agent", "SubtitleCloud v1.1");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) return out;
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
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 字幕库 zimuku.cn 公开搜索页解析（免 Key）。只解析公开页面，不碰付费墙。 */
    private List<SubtitleItem> searchZimuku(String q) {
        List<SubtitleItem> out = new ArrayList<>();
        try {
            String url = "https://www.zimuku.cn/search?q=" + URLEncoder.encode(q, "UTF-8");
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) return out;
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
        } catch (Exception ignored) {
        }
        return out;
    }

    // ---------- 生成字幕模板（搜不到时的兜底） ----------
    private void generateTemplate() {
        String q = etQuery.getText().toString().trim();
        if (q.isEmpty()) {
            Toast.makeText(this, "请先输入电影 / 剧名", Toast.LENGTH_SHORT).show();
            return;
        }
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
        String fileName = q.replaceAll("[\\\\/:*?\"<>|]", "_") + "_字幕模板.srt";
        try {
            java.io.File tmp = new java.io.File(getCacheDir(), fileName);
            java.io.FileWriter w = new java.io.FileWriter(tmp);
            w.write(sb.toString());
            w.close();
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.fromFile(tmp));
            req.setTitle(fileName);
            req.setDescription("字幕模板（待翻译/待校对）");
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            dm.enqueue(req);
            tvStatus.setText("已生成字幕模板并开始下载到“下载”文件夹：" + fileName
                    + "（标注待翻译/待校对，不是翻译好的字幕）。");
            Toast.makeText(this, "模板已生成，正在下载", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "生成失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String fmtTime(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return String.format(Locale.US, "%02d:%02d:%02d,000", h, m, s);
    }

    // ---------- 下载 ----------
    private void downloadItem(SubtitleItem item) {
        if (item.downloadUrl.startsWith("os:")) {
            new Thread(() -> {
                try {
                    String apiKey = resolveApiKey();
                    URL u = new URL("https://api.opensubtitles.com/api/v1/download");
                    HttpURLConnection c = (HttpURLConnection) u.openConnection();
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Api-Key", apiKey);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setRequestProperty("User-Agent", "SubtitleCloud v1.1");
                    c.getOutputStream().write(
                            ("{\"file_id\":" + item.downloadUrl.substring(3) + "}").getBytes("UTF-8"));
                    if (c.getResponseCode() == 200) {
                        String link = new JSONObject(readAll(c)).optString("link", "");
                        if (!link.isEmpty()) {
                            runOnUiThread(() -> enqueueDownload(link, item.title + ".srt"));
                            return;
                        }
                    }
                    runOnUiThread(() -> Toast.makeText(this, "换取下载链接失败，请重试",
                            Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "下载失败：" + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }).start();
        } else {
            Toast.makeText(this, "正在打开字幕详情页，请在页面内点下载", Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, Uri.parse(item.downloadUrl)));
        }
    }

    private void enqueueDownload(String url, String fileName) {
        DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
        req.setTitle(fileName);
        req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
        req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        dm.enqueue(req);
        Toast.makeText(this, "开始下载到“下载”文件夹", Toast.LENGTH_SHORT).show();
    }

    // ---------- API Key 说明（v1.1 已内置，无需手动填写） ----------
    private void showApiKeyDialog() {
        new AlertDialog.Builder(this)
                .setTitle("OpenSubtitles API Key")
                .setMessage("源码版未内置 Key：请在 MainActivity.java 的 BUILTIN_API_KEY 处填入"
                        + "自己在 opensubtitles.com 免费注册的 Key，再重新编译。"
                        + "Release 里发布的 APK 是已内置 Key 的完整版，直接点“云端搜索”就能用。"
                        + "免费版按 OpenSubtitles 官网套餐表：每 24 小时可下载 5 次，"
                        + "每秒每 IP 最多 5 次 API 请求。")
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
