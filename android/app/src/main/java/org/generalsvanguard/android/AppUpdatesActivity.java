package org.generalsvanguard.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.nio.file.Files;

/** Checks the APK release channel independently of the game's downloadable data packs. */
public final class AppUpdatesActivity extends Activity {
    private static final int INSTALL_PERMISSION = 1;
    private PackageInfo installed;
    private AppUpdate.Release available;
    private boolean verified;
    private Button check;
    private Button action;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = Ui.page(this);
        Ui.title(this, page, getString(R.string.app_update_title), null);
        LinearLayout card = Ui.card(this, page);
        try {
            installed = AppUpdate.installed(this);
        } catch (PackageManager.NameNotFoundException error) {
            Ui.text(this, card, 15, Ui.TEXT).setText(R.string.app_update_failed);
            return;
        }
        Ui.text(this, card, 15, Ui.MUTED).setText(getString(R.string.app_update_installed, installed.versionName));
        status = Ui.text(this, card, 15, Ui.TEXT);
        check = Ui.button(this, card, R.string.app_update_check, false, view -> check());
        action = Ui.button(this, card, R.string.app_update_download, true, view -> {
            if (verified) install();
            else download();
        });
        check();
    }

    private void check() {
        available = null;
        verified = false;
        status.setText(R.string.app_update_checking);
        setBusy(true);
        new Thread(() -> {
            try {
                AppUpdate.Release release = AppUpdate.check(installed);
                show(() -> {
                    if (release == null) {
                        status.setText(R.string.app_update_no_channel);
                    } else if (release.versionCode <= installed.getLongVersionCode()) {
                        status.setText(R.string.app_update_current);
                    } else {
                        available = release;
                        status.setText(getString(R.string.app_update_available, release.versionName,
                            Formatter.formatFileSize(this, release.size)));
                    }
                    setBusy(false);
                });
            } catch (IOException error) {
                failed(error, R.string.app_update_failed);
            }
        }, "vanguard-check-app-update").start();
    }

    private void download() {
        AppUpdate.Release release = available;
        if (release == null) return;
        setBusy(true);
        status.setText(getString(R.string.app_update_downloading, 0));
        new Thread(() -> {
            try {
                AppUpdate.download(getApplicationContext(), installed, release,
                    progress -> show(() -> status.setText(getString(R.string.app_update_downloading, progress))));
                show(() -> {
                    verified = true;
                    setBusy(false);
                    install();
                });
            } catch (AppUpdate.VerificationException error) {
                failed(error, R.string.app_update_invalid);
            } catch (IOException error) {
                failed(error, R.string.app_update_failed);
            }
        }, "vanguard-download-app-update").start();
    }

    private void install() {
        if (!verified || !Files.isRegularFile(AppUpdate.updateFile(this))) {
            verified = false;
            download();
            return;
        }
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                status.setText(R.string.app_update_permission);
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())), INSTALL_PERMISSION);
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(UpdateFileProvider.uri(this), AppUpdate.APK_MIME);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
            status.setText(R.string.app_update_ready);
        } catch (ActivityNotFoundException | SecurityException error) {
            failed(error, R.string.app_update_installer_failed);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == INSTALL_PERMISSION && verified && getPackageManager().canRequestPackageInstalls()) install();
    }

    private void setBusy(boolean busy) {
        check.setEnabled(!busy);
        action.setEnabled(!busy);
        action.setVisibility(!busy && available != null ? View.VISIBLE : View.GONE);
        action.setText(verified ? R.string.app_update_install : R.string.app_update_download);
    }

    private void show(Runnable action) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) action.run();
        });
    }

    private void failed(Exception error, int message) {
        Log.w("Vanguard", "Android app update failed", error);
        show(() -> {
            status.setText(message);
            setBusy(false);
        });
    }
}
