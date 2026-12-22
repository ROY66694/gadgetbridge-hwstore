/*  hwstore: 简易华为手表应用商店
    Part of a Gadgetbridge fork (AGPLv3). */
package nodomain.freeyourgadget.gadgetbridge.devices.huawei.store;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;

/**
 * One entry of the Huawei watch store catalog (index.json).
 */
public class HuaweiStoreApp {
    public final String packageName;
    public final String name;
    public final String versionName;
    public final int versionCode;
    public final long size;
    public final String sha256;
    public final String description;
    public final String downloadUrl;

    public HuaweiStoreApp(String packageName, String name, String versionName, int versionCode,
                          long size, String sha256, String description, String downloadUrl) {
        this.packageName = packageName;
        this.name = name;
        this.versionName = versionName;
        this.versionCode = versionCode;
        this.size = size;
        this.sha256 = sha256;
        this.description = description;
        this.downloadUrl = downloadUrl;
    }

    public static HuaweiStoreApp fromJson(JSONObject o, String baseUrl) throws JSONException {
        String pkg = o.getString("package");
        String name = o.optString("name", pkg);
        String versionName = o.optString("versionName", "");
        int versionCode = o.optInt("versionCode", 0);
        long size = o.optLong("size", -1L);
        String sha256 = o.optString("sha256", "");
        String description = o.optString("description", "");
        String download = o.getString("download");
        return new HuaweiStoreApp(pkg, name, versionName, versionCode, size, sha256, description,
                resolveUrl(baseUrl, download));
    }

    /** Resolve a possibly relative download path against the catalog URL. */
    public static String resolveUrl(String baseUrl, String relative) {
        try {
            URI base = URI.create(baseUrl);
            URI rel = URI.create(relative);
            return base.resolve(rel).toString();
        } catch (Exception e) {
            // fall back to naive join
            if (relative.startsWith("http://") || relative.startsWith("https://")
                    || relative.startsWith("file://") || relative.startsWith("content://")) {
                return relative;
            }
            int idx = baseUrl.lastIndexOf('/');
            if (idx < 0) return relative;
            String dir = baseUrl.substring(0, idx + 1);
            return dir + relative;
        }
    }

    public String displayLine1() {
        String v = versionName.isEmpty() ? ("(" + versionCode + ")") : ("v" + versionName);
        return name + "  " + v;
    }

    public String displayLine2() {
        StringBuilder sb = new StringBuilder();
        sb.append(packageName);
        if (size > 0) {
            if (size >= 1024 * 1024) {
                sb.append(" · ").append(String.format(java.util.Locale.ROOT, "%.2f MB", size / 1048576.0));
            } else {
                sb.append(" · ").append(String.format(java.util.Locale.ROOT, "%.1f KB", size / 1024.0));
            }
        }
        if (!description.isEmpty()) {
            sb.append(" · ").append(description);
        }
        return sb.toString();
    }
}