/*  hwstore: 简易华为手表应用商店
    Part of a Gadgetbridge fork (AGPLv3). */
package nodomain.freeyourgadget.gadgetbridge.devices.huawei.store;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Fetches the store catalog (index.json) and downloads app packages.
 * Supports http(s)://, file:// and content:// (through ContentResolver for the latter two).
 */
public class HuaweiStoreCatalog {

    public interface ProgressListener {
        void onProgress(int percent);
    }

    private static final int TIMEOUT_MS = 20000;
    private static final String UA = "Gadgetbridge-HuaweiStore/1.0";

    private HuaweiStoreCatalog() {
    }

    public static List<HuaweiStoreApp> fetch(Context context, String catalogUrl) throws IOException {
        String text = readText(context, catalogUrl);
        try {
            JSONObject root = new JSONObject(text);
            JSONArray array = root.optJSONArray("apps");
            List<HuaweiStoreApp> result = new ArrayList<>();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.optJSONObject(i);
                    if (obj == null) continue;
                    try {
                        result.add(HuaweiStoreApp.fromJson(obj, catalogUrl));
                    } catch (Exception ignored) {
                        // skip malformed entry
                    }
                }
            }
            return result;
        } catch (Exception e) {
            throw new IOException("目录 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    private static InputStream openStream(Context context, String url) throws IOException {
        if (url.startsWith("file://") || url.startsWith("content://")) {
            InputStream in = context.getContentResolver().openInputStream(Uri.parse(url));
            if (in == null) throw new IOException("无法打开 " + url);
            return in;
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", UA);
        int code = conn.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }
        return conn.getInputStream();
    }

    private static String readText(Context context, String url) throws IOException {
        try (InputStream in = openStream(context, url)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Downloads url into dest (atomically via a .part temp file) and returns the lowercase SHA-256 hex.
     */
    public static String download(Context context, String url, File dest, ProgressListener listener) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录 " + parent);
        }
        File part = new File(dest.getAbsolutePath() + ".part");
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IOException(e);
        }
        try (InputStream in = openStream(context, url);
             FileOutputStream out = new FileOutputStream(part)) {
            long total = -1;
            if (url.startsWith("http")) {
                // content length is not critical; progress is best effort
                total = -1;
            }
            byte[] buf = new byte[16384];
            long done = 0;
            int n;
            int lastPercent = -1;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                done += n;
                if (listener != null && total > 0) {
                    int p = (int) (done * 100 / total);
                    if (p != lastPercent) {
                        lastPercent = p;
                        listener.onProgress(p);
                    }
                }
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
        if (dest.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
        }
        if (!part.renameTo(dest)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("无法保存文件 " + dest);
        }
        return toHex(md.digest());
    }

    public static String sha256Of(File file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IOException(e);
        }
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        return toHex(md.digest());
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /**
     * Very cheap sanity check: the package must be either the "hw signed app" binary
     * (0xBE magic) or a zip (.hap wrapper containing signed.bin).
     */
    public static boolean looksLikeHuaweiAppPackage(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            int b0 = in.read();
            int b1 = in.read();
            if (b0 == 0xBE) return true;
            return b0 == 'P' && b1 == 'K';
        } catch (IOException e) {
            return false;
        }
    }
}