package com.henry.appmanager;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 纯原生零依赖日志导出与分享 Provider（替代 AndroidX FileProvider，体积 ~1 KB）。
 *
 * 仅在设置页版本号连击三下时按需采集本应用 UID 自己的 logcat 与运行环境摘要，
 * 写入应用私有缓存单文件后通过系统原生 ACTION_SEND 文件分享面板交由用户选择去向。
 * exported=false + grantUriPermissions=true + 只读打开固定单文件，杜绝路径穿越。
 */
public class LogShareProvider extends ContentProvider {

    static final String CACHE_FILE_NAME = "mineapp_log.txt";
    private static final int MAX_LOG_CHARS = 240 * 1024;

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveTarget(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("no_context");
        String path = uri.getPath();
        if (!("/" + CACHE_FILE_NAME).equals(path)) {
            throw new FileNotFoundException("forbidden_path");
        }
        File f = new File(ctx.getCacheDir(), CACHE_FILE_NAME);
        if (!f.isFile()) throw new FileNotFoundException("missing_log");
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode == null || !"r".equals(mode)) {
            throw new SecurityException("read_only");
        }
        return ParcelFileDescriptor.open(resolveTarget(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "text/plain";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveTarget(uri);
            String name = uri.getQueryParameter("name");
            if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("\\")) {
                name = CACHE_FILE_NAME;
            }
            String[] cols = (projection != null && projection.length > 0)
                    ? projection
                    : new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
            MatrixCursor c = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = name;
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = Long.valueOf(f.length());
                } else if ("_data".equals(cols[i])) {
                    row[i] = f.getAbsolutePath();
                } else {
                    row[i] = null;
                }
            }
            c.addRow(row);
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }

    /** 采集本应用运行摘要与自身 UID logcat，写入缓存并拉起系统原生文件分享面板。 */
    public static String exportAndShare(Context ctx, boolean zh) {
        JSONObject o = new JSONObject();
        try {
            if (ctx == null) {
                o.put("ok", false);
                o.put("msg", "no_context");
                return o.toString();
            }
            String pkg = ctx.getPackageName();
            String verName = "unknown";
            int verCode = 0;
            try {
                PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
                if (pi.versionName != null) verName = pi.versionName;
                verCode = pi.versionCode;
            } catch (Throwable ignored) { }

            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String nowIso = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date());
            String edition = pkg.endsWith(".multi") ? "multi" : "classic";
            String displayName = "MineApp-" + verName + "-" + edition + "-" + stamp + ".txt";

            StringBuilder sb = new StringBuilder(16384);
            sb.append("========== MineApp Diagnostic Log ==========\n");
            sb.append("Exported : ").append(nowIso).append('\n');
            sb.append("Package  : ").append(pkg).append(" (").append(edition).append(")\n");
            sb.append("Version  : ").append(verName).append(" (").append(verCode).append(")\n");
            sb.append("Device   : ").append(Build.MANUFACTURER).append(' ')
              .append(Build.MODEL).append(" [").append(Build.DEVICE).append("]\n");
            sb.append("Android  : ").append(Build.VERSION.RELEASE)
              .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("Build    : ").append(Build.FINGERPRINT).append('\n');
            sb.append("PID      : ").append(android.os.Process.myPid()).append('\n');
            try {
                sb.append("Safety   : ").append(PkgSafety.statusJson(ctx)).append('\n');
            } catch (Throwable ignored) { }
            try {
                sb.append("Power    : ").append(AppOpsPower.readLivePower(ctx).toString()).append('\n');
            } catch (Throwable ignored) { }
            try {
                android.content.SharedPreferences sp = ctx.getSharedPreferences("app", 0);
                JSONObject idx = new JSONObject(sp.getString("locIndex", "{}"));
                JSONObject st = new JSONObject();
                st.put("count", idx.length());
                st.put("page", sp.getInt("locIndexPage", 0));
                long at = sp.getLong("locIndexAt", 0L);
                st.put("at", at);
                st.put("ready", at > 0L);
                st.put("a11y_ready", A11yService.ready());
                st.put("channel", sp.getString("execChannel", "adb"));
                sb.append("Index    : ").append(st).append('\n');
            } catch (Throwable ignored) { }
            sb.append("\n========== App Logcat (Own UID, Last 1500 Lines) ==========\n");

            String logcat = readOwnLogcat();
            if (logcat.isEmpty()) {
                sb.append("(empty logcat)\n");
            } else {
                sb.append(logcat);
                if (!logcat.endsWith("\n")) sb.append('\n');
            }
            sb.append("\n========== Index/Locate Breadcrumbs (Ring, Last 300) ==========\n");
            String ring = Bridge.diagnosticTail();
            if (ring.isEmpty()) {
                sb.append("(empty)\n");
            } else {
                sb.append(ring);
                if (!ring.endsWith("\n")) sb.append('\n');
            }
            File locLog = null;
            try {
                File dir = ctx.getExternalFilesDir(null);
                if (dir != null) locLog = new File(dir, "loc.log");
            } catch (Throwable ignored) { }
            String tail = readTextTail(locLog, 32 * 1024);
            if (!tail.isEmpty()) {
                sb.append("\n========== loc.log Tail (Last 32 KB) ==========\n");
                sb.append(tail);
                if (!tail.endsWith("\n")) sb.append('\n');
            }

            byte[] bytes = sb.toString().getBytes("UTF-8");
            File out = new File(ctx.getCacheDir(), CACHE_FILE_NAME);
            FileOutputStream fos = new FileOutputStream(out);
            try {
                fos.write(bytes);
            } finally {
                fos.close();
            }

            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(pkg + ".logs")
                    .appendPath(CACHE_FILE_NAME)
                    .appendQueryParameter("name", displayName)
                    .build();

            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, displayName);
            send.setClipData(ClipData.newRawUri(displayName, uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            Intent chooser = Intent.createChooser(send, zh ? "分享 MineApp 日志" : "Share MineApp Log");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);

            o.put("ok", true);
            o.put("name", displayName);
            o.put("bytes", bytes.length);
            return o.toString();
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
            return o.toString();
        }
    }

    /** 只读文件尾部指定字节；从中间截断时丢掉第一行残片，避免 UTF-8 半个字符。 */
    private static String readTextTail(File file, int maxBytes) {
        if (file == null || !file.isFile() || file.length() <= 0 || maxBytes <= 0) return "";
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long len = raf.length();
            int want = (int) Math.min(len, maxBytes);
            long start = len - want;
            raf.seek(start);
            byte[] buf = new byte[want];
            raf.readFully(buf);
            String s = new String(buf, "UTF-8");
            if (start > 0) {
                int nl = s.indexOf('\n');
                if (nl >= 0) s = s.substring(nl + 1);
            }
            return s;
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Throwable ignored) { }
            }
        }
    }

    /** 离线无需 ADB：Android logd 允许应用直接读取自身 UID 的日志缓冲（含上次崩溃栈）。 */
    private static String readOwnLogcat() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] {
                "logcat", "-d", "-v", "threadtime", "-t", "1500"
            });
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(16384);
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() + line.length() + 1 > MAX_LOG_CHARS) {
                    // 保留最新尾部：截断前面较旧内容
                    sb.delete(0, Math.min(sb.length(), 64 * 1024));
                }
                sb.append(line).append('\n');
            }
            br.close();
            return sb.toString();
        } catch (Throwable t) {
            return "(logcat unavailable: " + t + ")\n";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) { }
            }
        }
    }
}
