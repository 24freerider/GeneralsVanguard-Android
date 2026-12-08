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

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        Intent intent = getIntent();
        List<Uri> shared = sharedZips(intent);
        boolean manage = ACTION_MANAGE_DATA.equals(intent.getAction()) || !shared.isEmpty();
        if (!manage && hasGameData()) {
            openGame();
            return;
        }

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        int inset = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(inset, inset * 2, inset, inset);
        setContentView(layout);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(28);
        layout.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, inset, 0, inset);
        layout.addView(status);

        play = button(layout, R.string.play, v -> openGame());

        update = button(layout, R.string.update_data, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK_UPDATE));

        select = button(layout, R.string.import_data, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip"), PICK_GAME_DATA));

        selectFolder = button(layout, R.string.import_folder, v -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_GAME_FOLDER));

        showStatus(null);
        if (!shared.isEmpty()) {
            startImport(PICK_UPDATE, shared);
        }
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
        boolean busy = importer != null;
        boolean ready = hasGameData();
        play.setEnabled(!busy && ready);
        update.setEnabled(!busy && ready);
        select.setEnabled(!busy && !ready);
        selectFolder.setEnabled(!busy && !ready);
        status.setText(busy ? getString(R.string.importing) : message != null ? message :
            getString(ready ? R.string.manage_data : R.string.select_data));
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
                    openGame();
                } else {
                    showStatus(message != null ? message :
                        getString(R.string.update_done, uris.size()));
                }
            });
        }, "game-data-import");
        showStatus(null);
        importer.start();
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream source = getContentResolver().openInputStream(uri);
        if (source == null) {
            throw new IOException("The selected document could not be opened.");
        }
        return source;
    }
}
