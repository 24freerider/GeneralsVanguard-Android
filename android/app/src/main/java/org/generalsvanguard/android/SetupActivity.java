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
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class SetupActivity extends Activity {
    /** The launcher shortcut that opens the data screen instead of the game. */
    static final String ACTION_MANAGE_DATA = "org.generalsvanguard.android.MANAGE_DATA";

    private static final int PICK_GAME_DATA = 1;
    private static final int PICK_GAME_FOLDER = 2;
    private static final int PICK_UPDATE = 3;

    private Thread importer;
    private TextView status;
    private Button select;
    private Button selectFolder;
    private Button update;
    private Button play;
    private Button download;
    private Button playOffline;
    private TextView step1;
    private TextView step2;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        Intent intent = getIntent();
        List<Uri> shared = sharedZips(intent);
        boolean manage = ACTION_MANAGE_DATA.equals(intent.getAction()) || !shared.isEmpty();
        boolean ready = !manage && hasGameData() && hasVanguardData();
        if (ready && gameRunning()) {
            openGame(); // Back to the running game, as before.
            return;
        }

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        int inset = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(inset, inset * 2, inset, inset);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(28);
        layout.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, inset, 0, inset);
        layout.addView(status);

        // Step 1: the player's own Zero Hour files.
        step1 = heading(layout, inset);
        selectFolder = button(layout, R.string.import_folder, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_GAME_FOLDER));
        select = button(layout, R.string.import_data, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip"), PICK_GAME_DATA));

        // Step 2: the Vanguard data ZIPs of the release desktop players run.
        step2 = heading(layout, inset);
        download = button(layout, R.string.download_data, v -> checkForData(true));
        update = button(layout, R.string.update_data, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK_UPDATE));

        // Step 3.
        play = button(layout, R.string.play, v -> openGame());
        playOffline = button(layout, R.string.play_offline, v -> openGame());

        showStatus(null);
        if (!shared.isEmpty()) {
            startImport(PICK_UPDATE, shared);
        } else if (ready) {
            // Like the desktop launcher: look for new Vanguard data, then start the game.
            checkForData(false);
        } else if (!manage && hasGameData()) {
            // Zero Hour is in but Vanguard data is not: fetch it without being asked.
            checkForData(true);
        }
    }

    private Path dataDir() {
        return getFilesDir().toPath().resolve("GameData");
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
                if (!interactive && (message != null || missing.isEmpty())) {
                    openGame();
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
        new android.app.AlertDialog.Builder(this)
            .setTitle(R.string.download_title)
            .setMessage(getString(R.string.download_confirm, bytes / (1024 * 1024)) + names)
            .setPositiveButton(R.string.download_start, (d, w) -> downloadData(manifest, missing))
            .setNegativeButton(hasVanguardData() ? R.string.play : android.R.string.cancel, (d, w) -> {
                if (hasVanguardData()) {
                    openGame();
                } else {
                    showStatus(null);
                }
            })
            .setCancelable(false)
            .show();
    }

    private void downloadData(VanguardDownloader.Manifest manifest,
            List<VanguardDownloader.Artifact> missing) {
        Path storage = getFilesDir().toPath();
        importer = new Thread(() -> {
            String failure = null;
            Path dir = getCacheDir().toPath().resolve("vanguard-download");
            try {
                GameDataImporter.deleteTree(dir);
                java.nio.file.Files.createDirectories(dir);
                // Phase one, as in the launcher: fetch and verify everything before touching the game.
                List<Path> files = new ArrayList<>();
                for (VanguardDownloader.Artifact a : missing) {
                    files.add(VanguardDownloader.download(manifest, a, dir, (name, done, total) ->
                        runOnUiThread(() -> status.setText(getString(R.string.downloading, name,
                            done / (1024 * 1024), total / (1024 * 1024))))));
                }
                // Phase two: unpack into the game data.
                stopGame();
                runOnUiThread(() -> status.setText(R.string.importing));
                for (int i = 0; i < files.size(); ++i) {
                    try (InputStream source = java.nio.file.Files.newInputStream(files.get(i))) {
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
                    GameDataImporter.deleteTree(dir);
                } catch (IOException ignored) {
                    // The cache folder is the system's to clear.
                }
            }
            String message = failure;
            runOnUiThread(() -> {
                importer = null;
                if (!isDestroyed()) {
                    showStatus(message != null ? message : getString(R.string.download_done));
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

    private TextView heading(LinearLayout layout, int inset) {
        TextView text = new TextView(this);
        text.setTextSize(18);
        text.setPadding(0, inset, 0, inset / 3);
        layout.addView(text);
        return text;
    }

    private Button button(LinearLayout layout, int text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(listener);
        layout.addView(button);
        return button;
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
        Intent game = new Intent(this, GameActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(game);
        finish();
    }

    /** The game runs in its own process and holds its files open; end it before changing them. */
    private void stopGame() {
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes == null) {
            return;
        }
        for (ActivityManager.RunningAppProcessInfo info : processes) {
            if (info.processName.endsWith(":game") && info.uid == Process.myUid()) {
                Process.killProcess(info.pid);
            }
        }
    }

    private void showStatus(String message) {
        showStatus(message, null);
    }

    private void showStatus(String message, String busyText) {
        boolean busy = importer != null;
        boolean ready = hasGameData();
        boolean vanguard = ready && hasVanguardData();
        step1.setText(getString(ready ? R.string.step1_done : R.string.step1));
        step2.setText(vanguard ? getString(R.string.step2_done,
            GameDataImporter.importedZips(getFilesDir().toPath().resolve("GameData"))) :
            getString(R.string.step2));
        select.setEnabled(!busy && !ready);
        selectFolder.setEnabled(!busy && !ready);
        update.setEnabled(!busy && ready);
        download.setEnabled(!busy && ready);
        play.setEnabled(!busy && vanguard);
        playOffline.setVisibility(ready && !vanguard ? android.view.View.VISIBLE : android.view.View.GONE);
        playOffline.setEnabled(!busy);
        status.setText(busy ? (busyText != null ? busyText : getString(R.string.importing)) : message != null ? message :
            getString(!ready ? R.string.select_data : vanguard ? R.string.ready : R.string.manage_data));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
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
