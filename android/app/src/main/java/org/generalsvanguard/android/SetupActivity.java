package org.generalsvanguard.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class SetupActivity extends Activity {
    /** The launcher shortcut that opens the data screen instead of the game. */
    static final String ACTION_MANAGE_DATA = "org.generalsvanguard.android.MANAGE_DATA";
    /** The launcher shortcut (and the smoke test) that starts the game without the menu. */
    static final String ACTION_PLAY = "org.generalsvanguard.android.PLAY";

    private static final int PICK_GAME_DATA = 1;
    private static final int PICK_GAME_FOLDER = 2;
    private static final int PICK_UPDATE = 3;
    private static final int PICK_VANGUARD_PACKS = 4;
    private static final String PACK_FOLDER = "vanguard-pack-folder";

    private Thread importer;
    private TextView status;
    private Button select;
    private Button selectFolder;
    private Button update;
    private Button play;
    private Button download;
    private Button packFolder;
    private Button playOffline;
    private Button copyGameLog;
    private TextView step1;
    private TextView step2;
    private TextView step2Note;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        Intent intent = getIntent();
        List<Uri> shared = sharedZips(intent);
        boolean manage = ACTION_MANAGE_DATA.equals(intent.getAction()) || !shared.isEmpty();
        boolean ready = !manage && hasGameData() && hasVanguardData();
        LinearLayout page = Ui.page(this);
        Ui.title(this, page, getString(R.string.app_name), getString(R.string.tagline));

        // The launcher's front: status, Play and Settings.
        LinearLayout home = Ui.card(this, page);
        status = Ui.text(this, home, 15, Ui.TEXT);
        play = Ui.button(this, home, R.string.play, true, v -> openGame());
        playOffline = Ui.button(this, home, R.string.play_offline, false, v -> openGame());
        Ui.button(this, home, R.string.settings, false,
            v -> startActivity(new Intent(this, SettingsActivity.class)));

        LinearLayout diagnostics = Ui.card(this, page);
        Switch diagnosticWindow = new Switch(this);
        diagnosticWindow.setText(R.string.diagnostic_window);
        diagnosticWindow.setTextColor(Ui.TEXT);
        diagnosticWindow.setChecked(Diagnostics.windowEnabled(this));
        diagnostics.addView(diagnosticWindow);
        diagnosticWindow.setOnCheckedChangeListener((button, checked) ->
            Diagnostics.setWindowEnabled(this, checked));
        copyGameLog = Ui.button(this, diagnostics, R.string.copy_game_log, false, v -> copyGameLog());

        // Step 1: the player's own Zero Hour files.
        LinearLayout one = Ui.card(this, page);
        step1 = Ui.heading(this, one);
        Ui.text(this, one, 13, Ui.MUTED).setText(R.string.step1_note);
        selectFolder = Ui.button(this, one, R.string.import_folder, false, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_GAME_FOLDER));
        select = Ui.button(this, one, R.string.import_data, false, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip"), PICK_GAME_DATA));

        // Step 2: the Vanguard data ZIPs of the release desktop players run.
        LinearLayout two = Ui.card(this, page);
        step2 = Ui.heading(this, two);
        step2Note = Ui.text(this, two, 13, Ui.MUTED);
        download = Ui.button(this, two, R.string.download_data, false, v -> checkForData(true));
        packFolder = Ui.button(this, two, R.string.pack_folder, false, v -> choosePackFolder());
        update = Ui.button(this, two, R.string.update_data, false, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK_UPDATE));

        showStatus(null);
        if (ready && state == null && (gameRunning() || ACTION_PLAY.equals(intent.getAction()))) {
            openGame();
        } else if (!shared.isEmpty()) {
            startImport(PICK_UPDATE, shared);
        } else if (ready) {
            // Like the desktop launcher: look for new Vanguard data while the player looks at the menu.
            checkForData(false);
        } else if (!manage && hasGameData()) {
            // Zero Hour is in but Vanguard data is not: fetch it without being asked.
            checkForData(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        copyGameLog.setVisibility(Diagnostics.hasSessionLog(this) ? View.VISIBLE : View.GONE);
    }

    private void copyGameLog() {
        if (!Diagnostics.hasSessionLog(this)) {
            return;
        }
        try {
            Diagnostics.copy(this, R.string.copy_game_log, Diagnostics.gameLogTail(this, 96 * 1024));
            Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show();
        } catch (IOException error) {
            Toast.makeText(this, R.string.game_log_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private Path dataDir() {
        return getFilesDir().toPath().resolve("GameData");
    }

    private String packFolderUri() {
        return getPreferences(MODE_PRIVATE).getString(PACK_FOLDER, null);
    }

    private void choosePackFolder() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK_VANGUARD_PACKS);
    }

    /**
     * Reads the signed manifest and lists the data ZIPs not installed yet. interactive: the
     * player pressed the button, so report every outcome. Otherwise this is the start-up check:
     * nothing new, no network or any failure starts the game, as the launcher does.
     */
    private void checkForData(boolean interactive) {
        if (importer != null) {
            return;
        }
        importer = new Thread(() -> {
            String failure = null;
            VanguardDownloader.Manifest manifest = null;
            List<VanguardDownloader.Artifact> missing = new ArrayList<>();
            try {
                manifest = VanguardDownloader.fetchManifest(interactive ? 15000 : 4000);
                long held = GameDataImporter.manifestOrdinal(dataDir());
                if (manifest.ordinal < held) {
                    throw new IOException("The published Vanguard manifest is older than the installed one.");
                }
                List<String> installed = GameDataImporter.importedZipNames(dataDir());
                for (VanguardDownloader.Artifact a : manifest.data()) {
                    if (!installed.contains(a.name)) {
                        missing.add(a);
                    }
                }
            } catch (IOException | RuntimeException error) {
                Log.w("Vanguard", "Vanguard data check failed", error);
                failure = getString(R.string.download_failed, error.getLocalizedMessage());
            }
            String message = failure;
            VanguardDownloader.Manifest found = manifest;
            runOnUiThread(() -> {
                importer = null;
                if (isDestroyed()) {
                    return;
                }
                if (!interactive && message != null) {
                    showStatus(getString(R.string.check_failed));
                } else if (!interactive && missing.isEmpty()) {
                    showStatus(getString(R.string.ready));
                } else if (message != null) {
                    showStatus(message);
                } else if (missing.isEmpty()) {
                    showStatus(getString(R.string.download_current));
                } else {
                    confirmDownload(found, missing);
                }
            });
        }, "vanguard-data-check");
        showStatus(null, getString(R.string.checking));
        importer.start();
    }

    private void confirmDownload(VanguardDownloader.Manifest manifest,
            List<VanguardDownloader.Artifact> missing) {
        long bytes = 0;
        StringBuilder names = new StringBuilder();
        for (VanguardDownloader.Artifact a : missing) {
            bytes += a.size;
            names.append("\n• ").append(a.name);
        }
        boolean useFolder = packFolderUri() != null;
        android.app.AlertDialog.Builder dialog = new android.app.AlertDialog.Builder(this)
            .setTitle(R.string.download_title)
            .setMessage(getString(useFolder ? R.string.pack_confirm : R.string.download_confirm,
                bytes / (1024 * 1024)) + names)
            .setPositiveButton(useFolder ? R.string.pack_install : R.string.download_start,
                (d, w) -> downloadData(manifest, missing))
            .setNegativeButton(hasVanguardData() ? R.string.play : android.R.string.cancel, (d, w) -> {
                if (hasVanguardData()) {
                    openGame();
                } else {
                    showStatus(null);
                }
            })
            .setCancelable(false);
        if (!useFolder) {
            dialog.setNeutralButton(R.string.pack_folder, (d, w) -> choosePackFolder());
        }
        dialog.show();
    }

    private void downloadData(VanguardDownloader.Manifest manifest,
            List<VanguardDownloader.Artifact> missing) {
        Path storage = getFilesDir().toPath();
        String folder = packFolderUri();
        importer = new Thread(() -> {
            String failure = null;
            boolean archiveSaveFailed = false;
            Path dir = null;
            try {
                dir = Files.createTempDirectory(getCacheDir().toPath(), "vanguard-download-");
                VanguardPackStorage archive = folder != null
                    ? new VanguardPackStorage(getContentResolver(), Uri.parse(folder)) : null;
                // Phase one, as in the launcher: fetch and verify everything before touching the game.
                List<Path> files = new ArrayList<>();
                for (VanguardDownloader.Artifact a : missing) {
                    Path file = null;
                    if (archive != null) {
                        try {
                            runOnUiThread(() -> status.setText(getString(R.string.pack_verifying, a.name)));
                            file = archive.restore(a, dir, (name, done, total) -> {});
                        } catch (IOException | RuntimeException error) {
                            Log.w("Vanguard", "Saved Vanguard ZIP could not be verified", error);
                        }
                    }
                    if (file == null) {
                        file = VanguardDownloader.download(manifest, a, dir, (name, done, total) ->
                            runOnUiThread(() -> status.setText(getString(R.string.downloading, name,
                                done / (1024 * 1024), total / (1024 * 1024)))));
                        if (archive != null) {
                            try {
                                runOnUiThread(() -> status.setText(getString(R.string.pack_saving, a.name)));
                                archive.save(a, file);
                            } catch (IOException | RuntimeException error) {
                                archiveSaveFailed = true;
                                Log.w("Vanguard", "Verified Vanguard ZIP could not be saved", error);
                            }
                        }
                    }
                    files.add(file);
                }
                // Phase two: unpack into the game data.
                stopGame();
                runOnUiThread(() -> status.setText(R.string.importing));
                for (int i = 0; i < files.size(); ++i) {
                    try (InputStream source = Files.newInputStream(files.get(i))) {
                        GameDataImporter.updateFromZip(source, storage);
                    }
                    GameDataImporter.recordZip(storage, missing.get(i).name);
                }
                GameDataImporter.recordManifestOrdinal(dataDir(), manifest.ordinal);
            } catch (IOException | RuntimeException error) {
                Log.e("Vanguard", "Vanguard data download failed", error);
                failure = getString(R.string.download_failed, error.getLocalizedMessage());
            } finally {
                try {
                    if (dir != null) {
                        GameDataImporter.deleteTree(dir);
                    }
                } catch (IOException ignored) {
                    // The cache folder is the system's to clear.
                }
            }
            String message = failure != null ? failure : getString(archiveSaveFailed
                ? R.string.pack_save_failed : R.string.download_done);
            runOnUiThread(() -> {
                importer = null;
                if (!isDestroyed()) {
                    showStatus(message);
                }
            });
        }, "vanguard-data-download");
        showStatus(null, getString(R.string.downloading_start));
        importer.start();
    }

    private boolean gameRunning() {
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes != null) {
            for (ActivityManager.RunningAppProcessInfo info : processes) {
                if (info.processName.endsWith(":game") && info.uid == Process.myUid()) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasGameData() {
        return GameDataImporter.hasGameData(getFilesDir().toPath().resolve("GameData"));
    }

    /** Vanguard data is in place once its patch folder holds an archive. */
    private boolean hasVanguardData() {
        return GameDataImporter.hasVanguardData(getFilesDir().toPath().resolve("GameData"));
    }

    /** ZIPs handed to the app with "Open with" or "Share". */
    @SuppressWarnings("deprecation") // The typed overloads need API 33; minSdk is 28.
    private static List<Uri> sharedZips(Intent intent) {
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            uris.add(intent.getData());
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                uris.add(uri);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            List<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) {
                uris.addAll(list);
            }
        }
        return uris;
    }

    private void openGame() {
        boolean diagnosticsEnabled = Diagnostics.windowEnabled(this);
        if (!gameRunning()) {
            Diagnostics.startSession(this, diagnosticsEnabled);
        }
        Intent game = new Intent(this, GameActivity.class)
            .putExtra(Diagnostics.EXTRA_WINDOW, diagnosticsEnabled)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // Keep this activity below the isolated game process. The game exits
        // that process after flushing its log, returning to this same screen.
        startActivity(game);
    }

    /** The game runs in its own process and holds its files open; end it before changing them. */
    private void stopGame() {
        GameSettings.stopGame(this);
    }

    private void showStatus(String message) {
        showStatus(message, null);
    }

    private void showStatus(String message, String busyText) {
        boolean busy = importer != null;
        boolean ready = hasGameData();
        boolean vanguard = ready && hasVanguardData();
        step1.setText(getString(ready ? R.string.step1_done : R.string.step1));
        step2.setText(getString(vanguard ? R.string.step2_done : R.string.step2));
        step2Note.setText(vanguard ? getString(R.string.step2_installed,
            GameDataImporter.importedZips(getFilesDir().toPath().resolve("GameData"))) :
            getString(R.string.step2_note));
        Ui.enable(select, !busy && !ready);
        Ui.enable(selectFolder, !busy && !ready);
        Ui.enable(update, !busy && ready);
        Ui.enable(download, !busy && ready);
        Ui.enable(packFolder, !busy);
        Ui.enable(play, !busy && vanguard);
        playOffline.setVisibility(ready && !vanguard ? android.view.View.VISIBLE : android.view.View.GONE);
        Ui.enable(playOffline, !busy);
        status.setText(busy ? (busyText != null ? busyText : getString(R.string.importing)) : message != null ? message :
            getString(!ready ? R.string.select_data : vanguard ? R.string.ready : R.string.manage_data));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == PICK_VANGUARD_PACKS && importer == null) {
            if (resultCode == RESULT_OK && result != null && result.getData() != null) {
                Uri folder = result.getData();
                int grant = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                try {
                    getContentResolver().takePersistableUriPermission(folder, grant);
                    String previous = packFolderUri();
                    getPreferences(MODE_PRIVATE).edit().putString(PACK_FOLDER, folder.toString()).apply();
                    if (previous != null && !previous.equals(folder.toString())) {
                        try {
                            getContentResolver().releasePersistableUriPermission(Uri.parse(previous), grant);
                        } catch (SecurityException ignored) {
                            // The old folder permission may already have been revoked.
                        }
                    }
                    if (hasGameData()) {
                        checkForData(true);
                        return;
                    }
                    showStatus(getString(R.string.pack_folder_selected));
                } catch (SecurityException error) {
                    showStatus(getString(R.string.pack_folder_failed));
                }
            } else {
                showStatus(null);
            }
            return;
        }
        if (resultCode != RESULT_OK || result == null || importer != null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = result.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); ++i) {
                uris.add(clip.getItemAt(i).getUri());
            }
        } else if (result.getData() != null) {
            uris.add(result.getData());
        }
        if (!uris.isEmpty()) {
            startImport(requestCode, uris);
        }
    }

    private void startImport(int requestCode, List<Uri> uris) {
        Path storage = getFilesDir().toPath();
        importer = new Thread(() -> {
            String failure = null;
            try {
                if (requestCode == PICK_GAME_FOLDER) {
                    GameFolderImporter.importFolder(getContentResolver(), uris.get(0), storage);
                } else if (requestCode == PICK_GAME_DATA) {
                    try (InputStream source = open(uris.get(0))) {
                        GameDataImporter.importZip(source, storage);
                    }
                } else {
                    stopGame();
                    for (Uri uri : uris) {
                        try (InputStream source = open(uri)) {
                            GameDataImporter.updateFromZip(source, storage);
                        }
                        GameDataImporter.recordZip(storage, displayName(uri));
                    }
                }
            } catch (IOException | SecurityException error) {
                Log.e("Vanguard", "Game data import failed", error);
                failure = getString(R.string.import_failed, error.getLocalizedMessage());
            }
            String message = failure;
            boolean updated = requestCode == PICK_UPDATE;
            runOnUiThread(() -> {
                importer = null;
                if (isDestroyed()) {
                    return;
                }
                if (message == null && !updated) {
                    // Zero Hour imported: step 2 runs by itself, as the launcher would.
                    showStatus(null);
                    checkForData(true);
                } else {
                    showStatus(message != null ? message :
                        getString(R.string.update_done, uris.size()));
                }
            });
        }, "game-data-import");
        showStatus(null);
        importer.start();
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (RuntimeException error) {
            Log.w("Vanguard", "No display name for " + uri, error);
        }
        return uri.getLastPathSegment();
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream source = getContentResolver().openInputStream(uri);
        if (source == null) {
            throw new IOException("The selected document could not be opened.");
        }
        return source;
    }
}
