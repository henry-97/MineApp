package com.henry.appmanager;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 纯原生零依赖只读文件分享 Provider（替代 AndroidX FileProvider）。
 *
 * 固定白名单路由，彻底杜绝路径穿越：
 *   - /mineapp_log.txt  诊断日志（text/plain）
 *   - /backup           归档/限制列表备份（application/json）
 *   - /apk/<pkg>        单 APK 应用直出（零拷贝直接读取 PackageManager.publicSourceDir）
 *   - /apks             Split APK 多分包合并的 .apks（application/zip）
 *
 * exported=false + grantUriPermissions=true + 只读打开，安全可控。
 */
public class LogShareProvider extends ContentProvider {

    static final String CACHE_FILE_NAME = "mineapp_log.txt";
    static final String BACKUP_CACHE_NAME = "mineapp_backup.json";
    static final String APKS_CACHE_NAME = "shared_splits.apks";
    private static final int MAX_LOG_CHARS = 240 * 1024;
    private static final Pattern PKG_RE = Pattern.compile("^[A-Za-z0-9._]{2,160}$");

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveTarget(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("no_context");
        String path = uri.getPath();
        if (path == null) throw new FileNotFoundException("forbidden_path");

        if (("/" + CACHE_FILE_NAME).equals(path)) {
            File f = new File(ctx.getCacheDir(), CACHE_FILE_NAME);
            if (!f.isFile()) throw new FileNotFoundException("missing_log");
            return f;
        }
        if ("/backup".equals(path)) {
            File f = new File(ctx.getCacheDir(), BACKUP_CACHE_NAME);
            if (!f.isFile()) throw new FileNotFoundException("missing_backup");
            return f;
        }
        if ("/apks".equals(path)) {
            File f = new File(new File(ctx.getCacheDir(), "share_apk"), APKS_CACHE_NAME);
            if (!f.isFile()) throw new FileNotFoundException("missing_apks");
            return f;
        }
        if (path.startsWith("/apk/")) {
            String targetPkg = path.substring(5);
            if (!PKG_RE.matcher(targetPkg).matches()) {
                throw new FileNotFoundException("bad_pkg");
            }
            File f = resolveSingleApkFile(ctx, targetPkg);
            if (f == null || !f.isFile()) throw new FileNotFoundException("missing_apk");
            return f;
        }
        throw new FileNotFoundException("forbidden_path");
    }

    private static File resolveSingleApkFile(Context ctx, String targetPkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            int flags = PackageManager.MATCH_UNINSTALLED_PACKAGES;
            ApplicationInfo ai = pm.getApplicationInfo(targetPkg, flags);
            String src = (ai.publicSourceDir != null && !ai.publicSourceDir.isEmpty())
                    ? ai.publicSourceDir : ai.sourceDir;
            if (src == null || src.isEmpty()) return null;
            File f = new File(src);
            return f.isFile() ? f : null;
        } catch (Throwable ignored) {
            return null;
        }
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
        if (uri == null || uri.getPath() == null) return "application/octet-stream";
        String p = uri.getPath();
        if (("/" + CACHE_FILE_NAME).equals(p)) return "text/plain";
        if ("/backup".equals(p)) return "application/json";
        if (p.startsWith("/apk/")) return "application/vnd.android.package-archive";
        if ("/apks".equals(p)) return "application/zip";
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveTarget(uri);
            String name = uri.getQueryParameter("name");
            if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("\\")) {
                name = f.getName();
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

    static String sanitizeFileName(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", "_");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) s = fallback;
        if (s.length() > 72) s = s.substring(0, 72).trim();
        return s.isEmpty() ? fallback : s;
    }

    /**
     * 清理应用缓存目录（含 Split APK 分享临时包 share_apk/shared_splits.apks、日志/备份分享缓存、
     * 外部缓存及残留安装包 update.apk / local_install.apk）。
     * 不触碰 getFilesDir()、shared_prefs/、app_webview/（localStorage）及用户下载目录备份。
     */
    static long clearAppCaches(Context ctx) {
        if (ctx == null) return 0L;
        long freed = 0L;
        try {
            freed += deleteChildren(ctx.getCacheDir());
        } catch (Throwable ignored) { }
        try {
            freed += deleteChildren(ctx.getExternalCacheDir());
        } catch (Throwable ignored) { }
        try {
            File extFiles = ctx.getExternalFilesDir(null);
            if (extFiles != null && extFiles.isDirectory()) {
                String[] staleApks = { "update.apk", "local_install.apk" };
                for (String name : staleApks) {
                    File f = new File(extFiles, name);
                    if (f.isFile()) {
                        long len = f.length();
                        if (f.delete()) freed += len;
                    }
                }
            }
        } catch (Throwable ignored) { }
        return freed;
    }

    private static long deleteChildren(File dir) {
        if (dir == null || !dir.isDirectory()) return 0L;
        File[] list = dir.listFiles();
        if (list == null) return 0L;
        long freed = 0L;
        for (File f : list) {
            freed += deleteTree(f);
        }
        return freed;
    }

    private static long deleteTree(File f) {
        if (f == null || !f.exists()) return 0L;
        long freed = 0L;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) freed += deleteTree(k);
            }
        } else {
            freed += f.length();
        }
        try { f.delete(); } catch (Throwable ignored) { }
        return freed;
    }

    private static void launchShareChooser(Context ctx, Uri uri, String mime,
                                           String displayName, String chooserTitle) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, displayName);
        send.setClipData(ClipData.newRawUri(displayName, uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, chooserTitle);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(chooser);
    }

    /**
     * 提取任意已安装（含已归档系统应用）的 APK 并通过系统分享面板分享：
     * - 单 APK 应用：零拷贝直出（0 额外磁盘占用，毫秒级拉起系统分享），后缀 .apk；
     * - Split APK 应用：以 STORED 模式无损合并所有分包至缓存 .apks 后分享，避免丢失原生库。
     */
    public static String shareAppApk(Context ctx, String targetPkg, boolean zh) {
        JSONObject o = new JSONObject();
        try {
            if (ctx == null || targetPkg == null || !PKG_RE.matcher(targetPkg.trim()).matches()) {
                o.put("ok", false);
                o.put("err", "bad_pkg");
                return o.toString();
            }
            String pkg = targetPkg.trim();
            PackageManager pm = ctx.getPackageManager();
            int flags = PackageManager.MATCH_UNINSTALLED_PACKAGES;
            PackageInfo pi;
            try {
                pi = pm.getPackageInfo(pkg, flags);
            } catch (Throwable e) {
                o.put("ok", false);
                o.put("err", "not_found");
                return o.toString();
            }
            ApplicationInfo ai = pi.applicationInfo;
            if (ai == null) {
                o.put("ok", false);
                o.put("err", "not_found");
                return o.toString();
            }

            String basePath = (ai.publicSourceDir != null && !ai.publicSourceDir.isEmpty())
                    ? ai.publicSourceDir : ai.sourceDir;
            File baseFile = (basePath == null || basePath.isEmpty()) ? null : new File(basePath);
            if (baseFile == null || !baseFile.isFile() || !baseFile.canRead()) {
                o.put("ok", false);
                o.put("err", "unreadable");
                return o.toString();
            }

            List<File> splits = new ArrayList<File>();
            if (ai.splitPublicSourceDirs != null && ai.splitPublicSourceDirs.length > 0) {
                for (String sp : ai.splitPublicSourceDirs) {
                    if (sp == null || sp.isEmpty()) continue;
                    File sf = new File(sp);
                    if (sf.isFile() && sf.canRead()) splits.add(sf);
                }
            }

            String label = pkg;
            try {
                CharSequence lb = pm.getApplicationLabel(ai);
                if (lb != null && lb.length() > 0) label = lb.toString();
            } catch (Throwable ignored) { }
            String ver = (pi.versionName == null) ? "" : pi.versionName.trim();
            String stem = sanitizeFileName(ver.isEmpty() ? label : (label + "_v" + ver), pkg);

            String myPkg = ctx.getPackageName();
            if (splits.isEmpty()) {
                String displayName = stem + ".apk";
                Uri uri = new Uri.Builder()
                        .scheme("content")
                        .authority(myPkg + ".logs")
                        .appendPath("apk")
                        .appendPath(pkg)
                        .appendQueryParameter("name", displayName)
                        .build();
                launchShareChooser(ctx, uri, "application/vnd.android.package-archive",
                        displayName, zh ? ("分享安装包 · " + label) : ("Share APK · " + label));
                o.put("ok", true);
                o.put("name", displayName);
                o.put("pkg", pkg);
                o.put("label", label);
                o.put("bytes", baseFile.length());
                o.put("split", false);
                return o.toString();
            }

            // Split APK：合并 base + 全部分包为无压缩 STORED .apks
            File dir = new File(ctx.getCacheDir(), "share_apk");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, APKS_CACHE_NAME);
            File tmp = new File(dir, APKS_CACHE_NAME + ".tmp");
            if (tmp.exists()) tmp.delete();

            List<File> allFiles = new ArrayList<File>(1 + splits.size());
            allFiles.add(baseFile);
            allFiles.addAll(splits);
            writeStoredZip(allFiles, tmp);
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) {
                throw new java.io.IOException("rename_apks_fail");
            }

            String displayName = stem + ".apks";
            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(myPkg + ".logs")
                    .appendPath("apks")
                    .appendQueryParameter("name", displayName)
                    .build();
            launchShareChooser(ctx, uri, "application/zip",
                    displayName, zh ? ("分享拆分安装包 · " + label) : ("Share Split APKs · " + label));
            o.put("ok", true);
            o.put("name", displayName);
            o.put("pkg", pkg);
            o.put("label", label);
            o.put("bytes", out.length());
            o.put("split", true);
            o.put("splitCount", allFiles.size());
            return o.toString();
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("err", "error");
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
            return o.toString();
        }
    }

    private static void writeStoredZip(List<File> files, File outZip) throws Exception {
        byte[] buf = new byte[65536];
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outZip));
        try {
            java.util.HashSet<String> usedNames = new java.util.HashSet<String>();
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                String entryName = (i == 0) ? "base.apk" : f.getName();
                if (!entryName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    entryName = "split_" + i + ".apk";
                }
                while (usedNames.contains(entryName)) {
                    entryName = "split_" + i + "_" + entryName;
                }
                usedNames.add(entryName);

                long size = f.length();
                CRC32 crc = new CRC32();
                FileInputStream in1 = new FileInputStream(f);
                try {
                    int r;
                    while ((r = in1.read(buf)) > 0) crc.update(buf, 0, r);
                } finally {
                    in1.close();
                }

                ZipEntry ze = new ZipEntry(entryName);
                ze.setMethod(ZipEntry.STORED);
                ze.setSize(size);
                ze.setCompressedSize(size);
                ze.setCrc(crc.getValue());
                zos.putNextEntry(ze);

                FileInputStream in2 = new FileInputStream(f);
                try {
                    int r;
                    while ((r = in2.read(buf)) > 0) zos.write(buf, 0, r);
                } finally {
                    in2.close();
                }
                zos.closeEntry();
            }
            zos.finish();
        } finally {
            zos.close();
        }
    }

    /** 将备份列表 JSON 写入私有缓存并拉起系统分享面板。 */
    public static String shareBackupJson(Context ctx, byte[] jsonBytes, String displayName, boolean zh) {
        JSONObject o = new JSONObject();
        try {
            if (ctx == null || jsonBytes == null || jsonBytes.length == 0) {
                o.put("ok", false);
                o.put("err", "empty");
                return o.toString();
            }
            String safeName = sanitizeFileName(displayName, "MineApp-backup.json");
            if (!safeName.toLowerCase(Locale.ROOT).endsWith(".json")) safeName += ".json";

            File out = new File(ctx.getCacheDir(), BACKUP_CACHE_NAME);
            FileOutputStream fos = new FileOutputStream(out);
            try {
                fos.write(jsonBytes);
            } finally {
                fos.close();
            }

            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(ctx.getPackageName() + ".logs")
                    .appendPath("backup")
                    .appendQueryParameter("name", safeName)
                    .build();
            launchShareChooser(ctx, uri, "application/json",
                    safeName, zh ? "分享 MineApp 列表备份" : "Share MineApp Backup");

            o.put("ok", true);
            o.put("name", safeName);
            o.put("bytes", jsonBytes.length);
            return o.toString();
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("err", "error");
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
            return o.toString();
        }
    }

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
                String snapshot = AdbService.batteryDiagnostic;
                if (!snapshot.isEmpty()) sb.append("Battery  : ").append(snapshot).append('\n');
                sb.append("Power    : ").append(AppOpsPower.readLivePower(ctx).toString()).append('\n');
            } catch (Throwable ignored) { }
            try {
                sb.append("PerfMode : ").append(AdbService.modeDiagnostic(ctx).toString()).append('\n');
            } catch (Throwable ignored) { }
            try {
                android.content.SharedPreferences sp = ctx.getSharedPreferences("app", 0);
                JSONObject idx = new JSONObject(sp.getString("locIndex", "{}"));
                JSONObject st = new JSONObject();
                st.put("count", idx.length());
                st.put("page", sp.getInt("locIndexPage", 0));
                long at = sp.getLong("locIndexAt", 0L);
                st.put("at", at);
                st.put("ready", at > 0L && idx.length()>0 && sp.getInt("locIndexPage",1)<=1);
                st.put("a11y_ready", A11yService.ready());
                st.put("channel", sp.getString("execChannel", "adb"));
                sb.append("Index    : ").append(st).append('\n');
            } catch (Throwable ignored) { }
            try {
                AdbService svc = AdbService.shared(ctx, null);
                sb.append("AutoRec  : ").append(AdbAutoRecover.diagnosticSummary(ctx, svc)).append('\n');
            } catch (Throwable ignored) { }
            try {
                sb.append("Clean    : ").append(ScreenOffCleaner.diagnosticSummary(ctx))
                        .append(" pinScreenOnKeep=").append(ArchiveShortcut.isScreenOnKeepEnabled(ctx))
                        .append(" pinKeepSec=").append(ArchiveShortcut.getKeepAliveSec(ctx))
                        .append('\n');
            } catch (Throwable ignored) { }
            sb.append("\n========== AdbService Op/Restrict Ring (Last 100) ==========\n");
            String opRing = AdbService.opDiagTail();
            if (opRing.isEmpty()) {
                sb.append("(empty)\n");
            } else {
                sb.append(opRing);
                if (!opRing.endsWith("\n")) sb.append('\n');
            }
            sb.append("\n========== App Logcat (MineApp Tags, Last 400 Lines) ==========\n");
            String tagLog = readMineAppTagLogcat();
            if (tagLog.isEmpty()) {
                sb.append("(empty)\n");
            } else {
                sb.append(tagLog);
                if (!tagLog.endsWith("\n")) sb.append('\n');
            }
            sb.append("\n========== App Logcat (Own UID, Noise-Filtered) ==========\n");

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
            String recHist = AdbAutoRecover.historyTail(ctx);
            if (!recHist.isEmpty()) {
                sb.append("\n========== AdbAutoRecover History (Last 24) ==========\n");
                sb.append(recHist);
                if (!recHist.endsWith("\n")) sb.append('\n');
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
            launchShareChooser(ctx, uri, "text/plain",
                    displayName, zh ? "分享 MineApp 日志" : "Share MineApp Log");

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

    /** 仅提取本应用自身核心 Tag 的日志，免疫厂商 libc/GC 高频刷屏挤出关键诊断行。 */
    private static String readMineAppTagLogcat() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] {
                "logcat", "-d", "-v", "threadtime", "-t", "400",
                "-s", "AdbService:V", "Bridge:V", "ShizukuShell:V", "RootShell:V",
                "MineAppA11y:V", "AdbAutoRecover:V", "MineAppPty:V",
                "KeepAlive:W", "ScreenOffCleaner:V", "ArchiveShortcut:V",
                "AndroidRuntime:E"
            });
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(8192);
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() + line.length() + 1 > MAX_LOG_CHARS / 2) {
                    sb.delete(0, Math.min(sb.length(), 32 * 1024));
                }
                sb.append(line).append('\n');
            }
            br.close();
            return sb.toString();
        } catch (Throwable t) {
            return "(tag logcat unavailable: " + t + ")\n";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) { }
            }
        }
    }

    /** 离线无需 ADB：Android logd 允许应用直接读取自身 UID 的日志缓冲（过滤高频 ROM 刷屏噪音）。 */
    private static String readOwnLogcat() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] {
                "logcat", "-d", "-v", "threadtime", "-t", "4000"
            });
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            java.util.ArrayDeque<String> kept = new java.util.ArrayDeque<String>(1200);
            int droppedSpam = 0;
            String line;
            while ((line = br.readLine()) != null) {
                if (line.contains("vendor.gpp.frc.enable")
                        || line.contains("updateVmProcessStateForGc")) {
                    droppedSpam++;
                    continue;
                }
                kept.addLast(line);
                if (kept.size() > 1200) kept.removeFirst();
            }
            br.close();
            StringBuilder sb = new StringBuilder(16384);
            if (droppedSpam > 0) {
                sb.append("(filtered ").append(droppedSpam).append(" repetitive ROM spam lines)\n");
            }
            for (String s : kept) {
                if (sb.length() + s.length() + 1 > MAX_LOG_CHARS) {
                    sb.delete(0, Math.min(sb.length(), 64 * 1024));
                }
                sb.append(s).append('\n');
            }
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
