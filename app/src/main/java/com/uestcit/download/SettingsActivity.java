package com.uestcit.download;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 设置：本包自更新、应用管理、内存分析、未知来源、二维码传 APK、U盘安装、厂内 XCDiagnostic，以及重启车机。
 */
public class SettingsActivity extends AppCompatActivity {

    /** 厂内诊断入口，与 vendor XCDiagnostic 主 Activity 一致。 */
    private static final ComponentName DIAGNOSTIC_MAIN = new ComponentName(
            "com.ecarx.diagnostic",
            "com.ecarx.diagnostic.MainActivity");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private DownloadInstaller installer;
    private UpdateChecker updateChecker;

    private TextView textLocalVersion;
    private TextView textUpdateStatus;
    private TextView textIconStyleHint;
    private TextView textSettingsLog;
    private Button btnDownloadUpdate;

    private UpdateChecker.UpdateInfo lastUpdateInfo;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        installer = new DownloadInstaller(this);
        updateChecker = new UpdateChecker(this);

        textLocalVersion = findViewById(R.id.text_local_version);
        textUpdateStatus = findViewById(R.id.text_update_status);
        textIconStyleHint = findViewById(R.id.text_icon_style_hint);
        textSettingsLog = findViewById(R.id.text_settings_log);
        btnDownloadUpdate = findViewById(R.id.btn_download_update);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_check_update).setOnClickListener(v -> checkUpdate());
        btnDownloadUpdate.setOnClickListener(v -> downloadAndInstallUpdate());
        findViewById(R.id.row_app_manage).setOnClickListener(v ->
                startActivity(new Intent(this, AppListActivity.class)));
        findViewById(R.id.row_mem_stats).setOnClickListener(v ->
                startActivity(new Intent(this, ProcessMemStatsActivity.class)));
        findViewById(R.id.row_unknown_sources).setOnClickListener(v ->
                startActivity(new Intent(this, UnknownSourcesActivity.class)));
        findViewById(R.id.row_qr_apk_transfer).setOnClickListener(v ->
                startActivity(new Intent(this, QrApkTransferActivity.class)));
        findViewById(R.id.row_usb_apk_install).setOnClickListener(v ->
                startActivity(new Intent(this, UsbApkInstallActivity.class)));
        findViewById(R.id.row_icon_style).setOnClickListener(v -> chooseIconStyle());
        findViewById(R.id.row_open_diagnostic).setOnClickListener(v -> openDiagnostic());
        findViewById(R.id.row_reboot_ihu).setOnClickListener(v -> confirmRebootIhu());

        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            textLocalVersion.setText(getString(R.string.local_version_fmt,
                    pi.versionName, pi.versionCode));
        } catch (Exception e) {
            textLocalVersion.setText("本机版本读取失败");
        }

        updateIconStyleHint();
    }

    /** 设置页「图标配色」当前值，如「桌面图标：跟随车机主题」。 */
    private void updateIconStyleHint() {
        textIconStyleHint.setText(getString(R.string.icon_style_current_fmt,
                getString(iconStyleLabelRes(IconController.getStyle(this)))));
    }

    private static int iconStyleLabelRes(int style) {
        switch (style) {
            case IconController.STYLE_DARK:
                return R.string.icon_style_dark;
            case IconController.STYLE_LIGHT:
                return R.string.icon_style_light;
            case IconController.STYLE_FOLLOW:
            default:
                return R.string.icon_style_follow;
        }
    }

    /** 单选对话框：切换桌面图标配色，立即写别名状态。 */
    private void chooseIconStyle() {
        final int[] styles = {
                IconController.STYLE_FOLLOW,
                IconController.STYLE_DARK,
                IconController.STYLE_LIGHT,
        };
        String[] labels = new String[styles.length];
        int checked = 0;
        int current = IconController.getStyle(this);
        for (int i = 0; i < styles.length; i++) {
            labels[i] = getString(iconStyleLabelRes(styles[i]));
            if (styles[i] == current) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.icon_style_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    boolean ok = IconController.setStyle(this, styles[which]);
                    updateIconStyleHint();
                    setLog(ok ? getString(R.string.toast_icon_style) : "切换图标失败（系统限制组件开关）");
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.app_dlg_cancel, null)
                .show();
    }

    /**
     * 显式拉起 XCDiagnostic；未安装或组件不可用时写入底栏 log。
     */
    private void openDiagnostic() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setComponent(DIAGNOSTIC_MAIN);
        try {
            startActivity(intent);
            setLog("已打开 Diagnostic");
        } catch (ActivityNotFoundException e) {
            setLog("Diagnostic 未安装或无法启动");
        } catch (Exception e) {
            String msg = e.getMessage();
            setLog("打开 Diagnostic 失败: " + (msg != null ? msg : e.getClass().getSimpleName()));
        }
    }

    /**
     * 二次确认后调用 {@link PowerManager#reboot(String)} 重启本机。
     * 需 Manifest REBOOT + system UID；失败时写底栏，不吞异常细节。
     */
    private void confirmRebootIhu() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_reboot_title)
                .setMessage(R.string.settings_reboot_msg)
                .setPositiveButton(R.string.app_dlg_ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        rebootIhu();
                    }
                })
                .setNegativeButton(R.string.app_dlg_cancel, null)
                .show();
    }

    /** 立即请求系统重启；正常路径进程会被干掉，走到 catch 才是失败。 */
    private void rebootIhu() {
        setLog("正在重启车机…");
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) {
                setLog("重启失败: PowerManager 不可用");
                return;
            }
            pm.reboot(null);
        } catch (Exception e) {
            String msg = e.getMessage();
            setLog("重启失败: " + (msg != null ? msg : e.getClass().getSimpleName()));
        }
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void checkUpdate() {
        if (!tryBeginBusy()) {
            return;
        }
        setLog("检测自更新…");
        io.execute(() -> {
            try {
                UpdateChecker.UpdateInfo info =
                        updateChecker.check(UpdateChecker.DEFAULT_BASE);
                mainHandler.post(() -> {
                    lastUpdateInfo = info;
                    textUpdateStatus.setText(info.message);
                    btnDownloadUpdate.setEnabled(info.updateAvailable
                            || (info.apkUrl != null && !info.apkUrl.isEmpty()));
                    setLog(info.message);
                    endBusy();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    textUpdateStatus.setText("失败: " + e.getMessage());
                    setLog("检测失败: " + e.getMessage());
                    endBusy();
                });
            }
        });
    }

    private void downloadAndInstallUpdate() {
        if (lastUpdateInfo == null || lastUpdateInfo.apkUrl == null) {
            setLog("请先检测更新");
            return;
        }
        if (!tryBeginBusy()) {
            return;
        }
        final String apkUrl = lastUpdateInfo.apkUrl;
        final List<String> fallbackUrls = lastUpdateInfo.apkFallbackUrls;
        setLog("开始下载…");
        io.execute(() -> {
            try {
                List<String> urlList = new ArrayList<>();
                if (apkUrl != null && !apkUrl.isEmpty()) {
                    urlList.add(apkUrl);
                }
                if (fallbackUrls != null) {
                    urlList.addAll(fallbackUrls);
                }
                File apk = installer.download(urlList, "self-update.apk", line ->
                        mainHandler.post(() -> setLog(line)));
                String result = installer.installApk(apk, line ->
                        mainHandler.post(() -> setLog(line)));
                mainHandler.post(() -> {
                    setLog(result);
                    endBusy();
                    InstallResultUi.showFromInstallResult(SettingsActivity.this, result);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    setLog("失败: " + e.getMessage());
                    endBusy();
                    InstallResultUi.show(SettingsActivity.this, false,
                            "安装失败：" + e.getMessage());
                });
            }
        });
    }

    private boolean tryBeginBusy() {
        if (busy) {
            setLog("忙，请稍候…");
            return false;
        }
        busy = true;
        return true;
    }

    private void endBusy() {
        busy = false;
    }

    private void setLog(String text) {
        if (text == null) {
            return;
        }
        // 底栏单行摘要；过长截断尾部
        String one = text.replace('\n', ' ').trim();
        if (one.length() > 160) {
            one = one.substring(0, 157) + "…";
        }
        textSettingsLog.setText(one);
    }
}
