/*  hwstore: 简易华为手表应用商店
    Part of a Gadgetbridge fork (AGPLv3).

    从 JSON 目录拉取应用列表 -> 下载到缓存目录 -> 校验 -> 交给现有的
    FwAppInstallerActivity / HuaweiInstallHandler / HuaweiUploadManager 0x28 上传管线安装。
*/
package nodomain.freeyourgadget.gadgetbridge.activities.huawei;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.devices.InstallHandler;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.store.HuaweiStoreApp;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.store.HuaweiStoreCatalog;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

/**
 * 极简版华为手表应用商店：
 *   - 目录是一个 JSON（index.json），可填 http(s)://、file:// 或 content:// 地址，会记住上次的地址；
 *   - 点击条目：下载包 -> SHA-256 校验 -> 打开 Gadgetbridge 已有的安装页面（用户再确认安装）；
 *   - 不负责账号/登录，连接与认证仍由 Gadgetbridge 本体的华为模块完成。
 */
public class HuaweiAppStoreActivity extends AbstractGBActivity {
    private static final String PREFS = "huawei_store";
    private static final String PREF_URL = "catalog_url";
    // 仅作占位，首次进入时请在输入框改成你自己的 index.json 地址（或 file:// 本地路径）
    private static final String DEFAULT_CATALOG_URL = "https://example.invalid/hwstore/index.json";

    private GBDevice device;
    private EditText urlEdit;
    private Button loadButton;
    private TextView statusView;
    private ProgressBar progressBar;
    private ListView listView;

    private final List<HuaweiStoreApp> apps = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private StoreAdapter adapter;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_huawei_app_store);

        @SuppressWarnings("deprecation")
        GBDevice d = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);
        device = d;
        if (device == null) {
            Toast.makeText(this, "没有收到设备信息，无法打开商店", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        urlEdit = findViewById(R.id.huawei_store_url);
        loadButton = findViewById(R.id.huawei_store_load);
        statusView = findViewById(R.id.huawei_store_status);
        progressBar = findViewById(R.id.huawei_store_progress);
        listView = findViewById(R.id.huawei_store_list);

        urlEdit.setText(prefs.getString(PREF_URL, DEFAULT_CATALOG_URL));
        loadButton.setOnClickListener(v -> {
            final String url = urlEdit.getText().toString().trim();
            if (!url.isEmpty()) {
                prefs.edit().putString(PREF_URL, url).apply();
                loadCatalog(url);
            }
        });

        adapter = new StoreAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < apps.size()) {
                onAppClicked(apps.get(position));
            }
        });

        String initial = urlEdit.getText().toString().trim();
        if (!initial.isEmpty() && !initial.contains("example.invalid")) {
            loadCatalog(initial);
        } else {
            statusView.setText("填好目录地址后点“加载目录”");
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void setBusy(boolean value) {
        busy = value;
        loadButton.setEnabled(!value);
        progressBar.setVisibility(value ? View.VISIBLE : View.GONE);
    }

    private void loadCatalog(final String url) {
        if (busy) return;
        setBusy(true);
        statusView.setText(R.string.huawei_store_loading);
        executor.execute(() -> {
            try {
                final List<HuaweiStoreApp> loaded = HuaweiStoreCatalog.fetch(this, url);
                runOnUiThread(() -> {
                    apps.clear();
                    apps.addAll(loaded);
                    adapter.notifyDataSetChanged();
                    setBusy(false);
                    if (loaded.isEmpty()) {
                        statusView.setText(R.string.huawei_store_empty);
                    } else {
                        statusView.setText(getString(R.string.huawei_store_loaded, loaded.size()));
                    }
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    statusView.setText(getString(R.string.huawei_store_error, String.valueOf(e.getMessage())));
                });
            }
        });
    }

    private File cacheDir() {
        File base = getExternalCacheDir();
        if (base == null) base = getCacheDir();
        return new File(base, "hwstore");
    }

    private File targetFile(HuaweiStoreApp app) {
        String safePkg = app.packageName.replaceAll("[^A-Za-z0-9._-]", "_");
        String safeVer = (app.versionName == null || app.versionName.isEmpty())
                ? String.valueOf(app.versionCode)
                : app.versionName.replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(cacheDir(), safePkg + "-" + safeVer + ".hap");
    }

    private void onAppClicked(final HuaweiStoreApp app) {
        if (busy) return;
        final File dest = targetFile(app);
        if (dest.exists() && dest.length() > 0) {
            installFile(dest);
            return;
        }
        setBusy(true);
        statusView.setText(getString(R.string.huawei_store_downloading, app.name));
        executor.execute(() -> {
            try {
                String actualSha = HuaweiStoreCatalog.download(this, app.downloadUrl, dest, null);
                if (app.sha256 != null && !app.sha256.isEmpty()
                        && !app.sha256.equalsIgnoreCase(actualSha)) {
                    //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                    runOnUiThread(() -> {
                        setBusy(false);
                        statusView.setText(R.string.huawei_store_sha_mismatch);
                    });
                    return;
                }
                if (!HuaweiStoreCatalog.looksLikeHuaweiAppPackage(dest)) {
                    //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                    runOnUiThread(() -> {
                        setBusy(false);
                        statusView.setText(R.string.huawei_store_bad_package);
                    });
                    return;
                }
                runOnUiThread(() -> {
                    setBusy(false);
                    statusView.setText(R.string.huawei_store_downloaded);
                    installFile(dest);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    statusView.setText(getString(R.string.huawei_store_error, String.valueOf(e.getMessage())));
                });
            }
        });
    }

    /**
     * 复用 Gadgetbridge 的安装入口：HuaweiCoordinator -> HuaweiInstallHandler -> FwAppInstallerActivity
     * （真正的上传安装仍由 HuaweiSupportProvider 的 0x28 文件上传管线完成）。
     */
    private void installFile(final File file) {
        final Uri uri = Uri.fromFile(file);
        final InstallHandler handler = device.getDeviceCoordinator()
                .findInstallHandler(uri, Bundle.EMPTY, this);
        if (handler == null || !handler.isValid()) {
            statusView.setText(R.string.huawei_store_not_compatible);
            Toast.makeText(this, R.string.huawei_store_not_compatible, Toast.LENGTH_LONG).show();
            return;
        }
        final Intent startIntent = new Intent(this, handler.getInstallActivity());
        startIntent.putExtra(GBDevice.EXTRA_DEVICE, device);
        startIntent.setAction(Intent.ACTION_VIEW);
        startIntent.setDataAndType(uri, null);
        startActivity(startIntent);
    }

    private class StoreAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return apps.size();
        }

        @Override
        public Object getItem(int position) {
            return apps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            if (convertView == null) {
                convertView = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
            }
            final HuaweiStoreApp app = apps.get(position);
            final TextView t1 = convertView.findViewById(android.R.id.text1);
            final TextView t2 = convertView.findViewById(android.R.id.text2);
            t1.setText(app.displayLine1());
            t2.setText(app.displayLine2());
            return convertView;
        }
    }
}