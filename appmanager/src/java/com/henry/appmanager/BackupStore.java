package com.henry.appmanager;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 归档与限制列表的备份/恢复存储层（零存储权限依赖）。
 *
 * - 默认保存位置：Android 10+ 经 MediaStore.Downloads 写入 Download/MineApp/；
 *   Android 8–9 优先写入 Download/MineApp/，权限不足时退回应用外置 Downloads 目录。
 * - 自定义保存位置：经 SAF ACTION_OPEN_DOCUMENT_TREE 持久化目录授权，通过 DocumentsContract 写入。
 * - 读取任意位置备份：经 SAF ACTION_OPEN_DOCUMENT 读入并严格校验包名，自动剔除 MineApp 自身包名。
 */
final class BackupStore {

    private static final String PREF_TREE_URI = "backup_tree_uri";
    private static final String PREF_TREE_LABEL = "backup_tree_label";
    private static final String PREF_LAST_FILE = "backup_last_file";
    private static final String DEFAULT_DIR_LABEL = "Download/MineApp";
    private static final int MAX_IMPORT_BYTES = 4 * 1024 * 1024;
    private static final Pattern PKG_RE = Pattern.compile("^[A-Za-z0-9._]{2,160}$");

    private BackupStore() { }

    static JSONObject stateJson(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences sp = ctx.getSharedPreferences("app", 0);
            String tree = sp.getString(PREF_TREE_URI, "");
            boolean custom = tree != null && !tree.trim().isEmpty();
            String label = custom ? sp.getString(PREF_TREE_LABEL, "") : DEFAULT_DIR_LABEL;
            if (label == null || label.trim().isEmpty()) {
                label = custom ? formatTreeLabel(Uri.parse(tree)) : DEFAULT_DIR_LABEL;
            }
            o.put("ok", true);
            o.put("custom", custom);
            o.put("dir", label);
            o.put("last_file", sp.getString(PREF_LAST_FILE, ""));
        } catch (Throwable e) {
            try { o.put("ok", false); } catch (Exception ignored) { }
        }
        return o;
    }

    static JSONObject resetDir(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences("app", 0);
            String old = sp.getString(PREF_TREE_URI, "");
            if (old != null && !old.isEmpty()) {
                try {
                    int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                    ctx.getContentResolver().releasePersistableUriPermission(Uri.parse(old), flags);
                } catch (Throwable ignored) { }
            }
            sp.edit().remove(PREF_TREE_URI).remove(PREF_TREE_LABEL).apply();
        } catch (Throwable ignored) { }
        return stateJson(ctx);
    }

    static JSONObject saveCustomDir(Context ctx, Uri treeUri) {
        JSONObject o = new JSONObject();
        try {
            if (ctx == null || treeUri == null) {
                o.put("ok", false);
                o.put("cancelled", true);
                return o;
            }
            int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            try {
                ctx.getContentResolver().takePersistableUriPermission(treeUri, flags);
            } catch (Throwable ignored) { }
            String label = formatTreeLabel(treeUri);
            ctx.getSharedPreferences("app", 0).edit()
                    .putString(PREF_TREE_URI, treeUri.toString())
                    .putString(PREF_TREE_LABEL, label)
                    .apply();
            o = stateJson(ctx);
        } catch (Throwable e) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
        }
        return o;
    }

    static String formatTreeLabel(Uri treeUri) {
        if (treeUri == null) return DEFAULT_DIR_LABEL;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId != null && !docId.isEmpty()) {
                int colon = docId.indexOf(':');
                if (colon >= 0) {
                    String vol = docId.substring(0, colon);
                    String rel = docId.substring(colon + 1);
                    if ("primary".equalsIgnoreCase(vol)) {
                        return rel.isEmpty() ? "Internal/" : rel;
                    }
                    return rel.isEmpty() ? (vol + "/") : (vol + "/" + rel);
                }
                return docId;
            }
        } catch (Throwable ignored) { }
        String seg = treeUri.getLastPathSegment();
        return (seg == null || seg.isEmpty()) ? DEFAULT_DIR_LABEL : seg;
    }

    private static JSONArray observedSubset(Set<String> restricted, JSONArray input) {
        Set<String> observed=sanitizePkgSet(input);
        JSONArray out=new JSONArray();
        for(String pkg:restricted)if(observed.contains(pkg))out.put(pkg);
        return out;
    }

    static JSONObject buildBackupPayload(Context ctx, JSONArray archivedIn,
                                         JSONArray restrictedIn, JSONObject labelsIn, JSONArray observedIn) throws Exception {
        Set<String> archived = sanitizePkgSet(archivedIn);
        Set<String> restricted = sanitizePkgSet(restrictedIn);
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());

        JSONObject doc = new JSONObject();
        doc.put("v", 2);
        doc.put("app", "MineApp");
        doc.put("app_version", BuildCfg.APP_VERSION);
        doc.put("exported_at", now);
        doc.put("device", (Build.MANUFACTURER + " " + Build.MODEL).trim());

        JSONArray aArr = new JSONArray();
        for (String p : archived) aArr.put(p);
        JSONArray rArr = new JSONArray();
        for (String p : restricted) rArr.put(p);
        doc.put("archived", aArr);
        doc.put("restricted", rArr);
        doc.put("observed_restricted", observedSubset(restricted,observedIn));

        if (labelsIn != null && labelsIn.length() > 0) {
            JSONObject cleanLabels = new JSONObject();
            for (String p : archived) {
                String lb = labelsIn.optString(p, "");
                if (!lb.isEmpty()) cleanLabels.put(p, lb);
            }
            for (String p : restricted) {
                String lb = labelsIn.optString(p, "");
                if (!lb.isEmpty()) cleanLabels.put(p, lb);
            }
            if (cleanLabels.length() > 0) doc.put("labels", cleanLabels);
        }
        return doc;
    }

    static String defaultFileName() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return "MineApp-backup-" + stamp + ".json";
    }

    /** 保存备份 JSON 到默认下载目录（Download/MineApp）或用户自定义 SAF 目录，并同步写入缓存供分享。 */
    static JSONObject saveBackup(Context ctx, JSONArray archivedIn,
                                 JSONArray restrictedIn, JSONObject labelsIn, JSONArray observedIn) {
        JSONObject out = new JSONObject();
        try {
            JSONObject doc = buildBackupPayload(ctx, archivedIn, restrictedIn, labelsIn,observedIn);
            int aCnt = doc.getJSONArray("archived").length();
            int rCnt = doc.getJSONArray("restricted").length();
            byte[] bytes = (doc.toString(2) + "\n").getBytes("UTF-8");
            String fileName = defaultFileName();

            // 顺手落一份缓存，用户紧接着点「分享」时也能直接拿到
            try {
                File cache = new File(ctx.getCacheDir(), LogShareProvider.BACKUP_CACHE_NAME);
                FileOutputStream cf = new FileOutputStream(cache);
                try { cf.write(bytes); } finally { cf.close(); }
            } catch (Throwable ignored) { }

            SharedPreferences sp = ctx.getSharedPreferences("app", 0);
            String treeStr = sp.getString(PREF_TREE_URI, "");
            boolean custom = treeStr != null && !treeStr.trim().isEmpty();
            String savedLocation;

            if (custom) {
                Uri treeUri = Uri.parse(treeStr);
                String dirLabel = sp.getString(PREF_TREE_LABEL, formatTreeLabel(treeUri));
                ContentResolver cr = ctx.getContentResolver();
                String docId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                Uri created = DocumentsContract.createDocument(
                        cr, parentUri, "application/json", fileName);
                if (created == null) {
                    out.put("ok", false);
                    out.put("err", "custom_dir_fail");
                    return out;
                }
                OutputStream os = cr.openOutputStream(created, "wt");
                if (os == null) {
                    out.put("ok", false);
                    out.put("err", "custom_dir_fail");
                    return out;
                }
                try {
                    os.write(bytes);
                    os.flush();
                } finally {
                    os.close();
                }
                savedLocation = dirLabel + "/" + fileName;
            } else {
                savedLocation = writeToDefaultDownloads(ctx, fileName, bytes);
            }

            sp.edit().putString(PREF_LAST_FILE, savedLocation).apply();
            out.put("ok", true);
            out.put("file", fileName);
            out.put("location", savedLocation);
            out.put("archived_count", aCnt);
            out.put("restricted_count", rCnt);
            out.put("bytes", bytes.length);
            out.put("custom", custom);
            return out;
        } catch (SecurityException se) {
            try {
                out.put("ok", false);
                out.put("err", "dir_perm");
                out.put("msg", String.valueOf(se.getMessage()));
            } catch (Exception ignored) { }
            return out;
        } catch (Throwable e) {
            try {
                out.put("ok", false);
                out.put("err", "save_fail");
                out.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
            return out;
        }
    }

    private static String writeToDefaultDownloads(Context ctx, String fileName, byte[] bytes) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/MineApp");
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    OutputStream os = cr.openOutputStream(uri, "wt");
                    if (os != null) {
                        try {
                            os.write(bytes);
                            os.flush();
                        } finally {
                            os.close();
                        }
                        return DEFAULT_DIR_LABEL + "/" + fileName;
                    }
                }
            } catch (Throwable ignored) {
                // 极少数精简 ROM 缺少 MediaProvider 时退回应用外置目录
            }
        } else {
            try {
                File pub = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "MineApp");
                if (pub.exists() || pub.mkdirs()) {
                    File dst = new File(pub, fileName);
                    FileOutputStream fos = new FileOutputStream(dst);
                    try { fos.write(bytes); } finally { fos.close(); }
                    return DEFAULT_DIR_LABEL + "/" + fileName;
                }
            } catch (Throwable ignored) { }
        }
        File fallbackDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (fallbackDir == null) fallbackDir = ctx.getExternalFilesDir(null);
        if (fallbackDir == null) throw new java.io.IOException("storage_unavail");
        if (!fallbackDir.exists()) fallbackDir.mkdirs();
        File dst = new File(fallbackDir, fileName);
        FileOutputStream fos = new FileOutputStream(dst);
        try { fos.write(bytes); } finally { fos.close(); }
        return dst.getAbsolutePath();
    }

    /** 从任意 SAF Uri 读取并校验备份列表 JSON。 */
    static JSONObject readBackupUri(Context ctx, Uri uri) {
        JSONObject out = new JSONObject();
        try {
            if (ctx == null || uri == null) {
                out.put("ok", false);
                out.put("cancelled", true);
                return out;
            }
            String displayName = queryDisplayName(ctx, uri);
            InputStream in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                out.put("ok", false);
                out.put("err", "read_fail");
                out.put("file", displayName);
                return out;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
            try {
                byte[] buf = new byte[16384];
                int total = 0;
                int r;
                while ((r = in.read(buf)) > 0) {
                    total += r;
                    if (total > MAX_IMPORT_BYTES) {
                        out.put("ok", false);
                        out.put("err", "too_large");
                        out.put("file", displayName);
                        return out;
                    }
                    baos.write(buf, 0, r);
                }
            } finally {
                in.close();
            }

            String text = new String(baos.toByteArray(), "UTF-8").trim();
            if (text.startsWith("\uFEFF")) text = text.substring(1).trim();
            JSONObject doc;
            try {
                doc = new JSONObject(text);
            } catch (Throwable je) {
                out.put("ok", false);
                out.put("err", "bad_json");
                out.put("file", displayName);
                return out;
            }

            boolean hasA = doc.has("archived") || doc.has("frozen");
            boolean hasR = doc.has("restricted");
            if (!hasA && !hasR) {
                out.put("ok", false);
                out.put("err", "bad_format");
                out.put("file", displayName);
                return out;
            }

            JSONArray rawA = doc.optJSONArray("archived");
            if (rawA == null) rawA = doc.optJSONArray("frozen");
            JSONArray rawR = doc.optJSONArray("restricted");
            JSONArray observed=doc.optJSONArray("observed_restricted");
            if ((hasA&&rawA==null)||(hasR&&rawR==null)||
                    (doc.optInt("v",1)>=2&&observed==null)){
                return out.put("ok",false).put("err","bad_format").put("file",displayName);
            }
            Set<String> archived = sanitizePkgSet(rawA);
            Set<String> restricted = sanitizePkgSet(rawR);

            JSONArray aArr = new JSONArray();
            for (String p : archived) aArr.put(p);
            JSONArray rArr = new JSONArray();
            for (String p : restricted) rArr.put(p);

            out.put("ok", true);
            out.put("file", displayName);
            out.put("exported_at", doc.optString("exported_at", ""));
            out.put("device", doc.optString("device", ""));
            out.put("app_version", doc.optString("app_version", ""));
            out.put("archived", aArr);
            out.put("restricted", rArr);
            out.put("observed_restricted",observedSubset(restricted,observed));
            return out;
        } catch (Throwable e) {
            try {
                out.put("ok", false);
                out.put("err", "read_fail");
                out.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
            return out;
        }
    }

    static Set<String> sanitizePkgSet(JSONArray arr) {
        Set<String> out = new LinkedHashSet<String>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String p = arr.optString(i, "").trim();
            if (!PKG_RE.matcher(p).matches()) continue;
            // 绝不把 MineApp 自身（经典版/多通道版）纳入归档或限制恢复名单
            if ("com.henry.appmanager".equals(p) || "com.henry.appmanager.multi".equals(p)) continue;
            out.add(p);
        }
        return out;
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        String name = null;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri,
                    new String[] { OpenableColumns.DISPLAY_NAME },
                    null, null, null);
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                name = c.getString(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        if (name == null || name.trim().isEmpty()) {
            String seg = uri.getLastPathSegment();
            if (seg != null) {
                int slash = Math.max(seg.lastIndexOf('/'), seg.lastIndexOf(':'));
                name = slash >= 0 ? seg.substring(slash + 1) : seg;
            }
        }
        return name == null ? "" : name.trim();
    }
}
