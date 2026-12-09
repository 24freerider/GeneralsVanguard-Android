package org.generalsvanguard.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Some of the desktop launcher's settings, written where the game reads them. */
public final class SettingsActivity extends Activity {
    // Frame-rate choices, as the launcher's list: the value passed with -fps, 0 = game default, -1 = no cap.
    private static final int[] FPS_VALUES = {GameSettings.FPS_DEFAULT, 30, 60, 90, 120, GameSettings.FPS_UNLIMITED};
    // Options.ini StaticGameLOD names (GameLOD.cpp); null keeps whatever the game has (Custom included).
    private static final String[] DETAIL_VALUES = {null, "Low", "Medium", "High", "VeryHigh"};

    private Map<String, String> options;
    private Spinner fps;
    private Spinner detail;
    private Spinner renderer;
    private Switch governor;
    private Switch ground;
    private Switch fxLight;
    private Switch fog;
    private Switch money;
    private Switch onePan;
    private Switch debugMenu;
    private SeekBar zoom;
    private TextView zoomLabel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            options = GameSettings.read(GameSettings.optionsFile(this));
        } catch (IOException error) {
            Log.w("Vanguard", "Options.ini could not be read", error);
            options = new LinkedHashMap<>();
        }

        LinearLayout page = Ui.page(this);
        Ui.title(this, page, getString(R.string.settings), getString(R.string.settings_note));

        LinearLayout perf = Ui.card(this, page);
        Ui.heading(this, perf).setText(R.string.section_performance);
        fps = spinner(perf, R.string.fps_limit, R.array.fps_choices);
        int held = GameSettings.fpsLimit(this);
        for (int i = 0; i < FPS_VALUES.length; ++i) {
            if (FPS_VALUES[i] == held) {
                fps.setSelection(i);
            }
        }
        detail = spinner(perf, R.string.detail, R.array.detail_choices);
        String lod = options.get("StaticGameLOD");
        for (int i = 1; i < DETAIL_VALUES.length; ++i) {
            if (DETAIL_VALUES[i].equalsIgnoreCase(lod)) {
                detail.setSelection(i);
            }
        }
        governor = toggle(perf, R.string.look_governor, R.string.look_governor_note,
            GameSettings.bool(options, "GXLookGovernor", true));

        LinearLayout gfx = Ui.card(this, page);
        Ui.heading(this, gfx).setText(R.string.section_graphics);
        renderer = spinner(gfx, R.string.renderer, R.array.renderer_choices);
        renderer.setSelection(GameSettings.useVulkan(this) ? 1 : 0);
        ground = toggle(gfx, R.string.ground, R.string.ground_note,
            GameSettings.bool(options, "GXGround", true));
        fxLight = toggle(gfx, R.string.fx_light, R.string.fx_light_note,
            GameSettings.bool(options, "GXFxLight", false));
        fog = toggle(gfx, R.string.fog, R.string.fog_note,
            GameSettings.bool(options, "GXFogInterpolation", true));

        LinearLayout play = Ui.card(this, page);
        Ui.heading(this, play).setText(R.string.section_gameplay);
        onePan = toggle(play, R.string.one_pan, R.string.one_pan_note,
            GameSettings.bool(options, "GXTouchOneFingerPan", true));
        money = toggle(play, R.string.money, R.string.money_note,
            GameSettings.bool(options, "ShowMoneyPerMinute", false));
        zoomLabel = Ui.text(this, play, 15, Ui.TEXT);
        zoom = new SeekBar(this);
        zoom.setMax(28); // 2 to 30 percent, LookAtXlat's range
        zoom.setProgress(Math.max(2, Math.min(30, GameSettings.integer(options, "GXWheelZoomPercent", 10))) - 2);
        zoom.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        zoom.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        zoom.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { showZoom(); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        play.addView(zoom);
        showZoom();

        LinearLayout adv = Ui.card(this, page);
        Ui.heading(this, adv).setText(R.string.section_advanced);
        debugMenu = toggle(adv, R.string.debug_menu, R.string.debug_menu_note,
            GameSettings.bool(options, "DebugMenu", false));

        Ui.button(this, page, R.string.save, true, v -> save());
        Ui.button(this, page, R.string.reset, false, v -> {
            fps.setSelection(0);
            detail.setSelection(0);
            renderer.setSelection(0);
            governor.setChecked(true);
            ground.setChecked(true);
            fxLight.setChecked(false);
            fog.setChecked(true);
            money.setChecked(false);
            onePan.setChecked(true);
            zoom.setProgress(10 - 2);
            debugMenu.setChecked(false);
        });
        Ui.button(this, page, R.string.share_diagnostics, false, v -> shareDiagnostics());
    }

    /** Device, GPU, settings and the recent log, to send with a bug report. */
    private void shareDiagnostics() {
        Toast.makeText(this, R.string.collecting, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String report = Diagnostics.report(this);
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                new AlertDialog.Builder(this)
                    .setTitle(R.string.share_diagnostics)
                    .setPositiveButton(R.string.copy_diagnostics, (dialog, button) -> {
                        getSystemService(ClipboardManager.class).setPrimaryClip(
                            ClipData.newPlainText(getString(R.string.share_diagnostics), report));
                        Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show();
                    })
                    .setNeutralButton(R.string.send_diagnostics, (dialog, button) -> {
                        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Generals Vanguard Android diagnostics")
                            .putExtra(Intent.EXTRA_TEXT, report);
                        startActivity(Intent.createChooser(send, getString(R.string.share_diagnostics)));
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            });
        }, "diagnostics").start();
    }

    private void showZoom() {
        zoomLabel.setText(getString(R.string.zoom_step, zoom.getProgress() + 2));
    }

    private void save() {
        Map<String, String> changes = new LinkedHashMap<>();
        String lod = DETAIL_VALUES[detail.getSelectedItemPosition()];
        if (lod != null) {
            changes.put("StaticGameLOD", lod);
        }
        changes.put("GXLookGovernor", governor.isChecked() ? "yes" : "no");
        changes.put("GXGround", ground.isChecked() ? "yes" : "no");
        changes.put("GXFxLight", fxLight.isChecked() ? "yes" : "no");
        changes.put("GXFogInterpolation", fog.isChecked() ? "yes" : "no");
        changes.put("GXTouchOneFingerPan", onePan.isChecked() ? "yes" : "no");
        changes.put("ShowMoneyPerMinute", money.isChecked() ? "yes" : "no");
        // DebugFloatButton.cpp reads exactly "yes".
        changes.put("DebugMenu", debugMenu.isChecked() ? "yes" : "no");
        changes.put("GXWheelZoomPercent", Integer.toString(zoom.getProgress() + 2));
        Path file = GameSettings.optionsFile(this);
        try {
            // The running game writes Options.ini too; end it first so it cannot undo this.
            GameSettings.stopGame(this);
            GameSettings.write(file, changes);
            GameSettings.setFpsLimit(this, FPS_VALUES[fps.getSelectedItemPosition()]);
            GameSettings.setUseVulkan(this, renderer.getSelectedItemPosition() == 1);
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show();
            finish();
        } catch (IOException error) {
            Log.e("Vanguard", "Options.ini could not be written", error);
            Toast.makeText(this, getString(R.string.save_failed, error.getLocalizedMessage()),
                Toast.LENGTH_LONG).show();
        }
    }

    private Spinner spinner(LinearLayout parent, int label, int choices) {
        Ui.text(this, parent, 15, Ui.TEXT).setText(label);
        Spinner s = new Spinner(this, Spinner.MODE_DROPDOWN);
        ArrayAdapter<CharSequence> adapter = new ArrayAdapter<CharSequence>(this,
                android.R.layout.simple_spinner_item, getResources().getTextArray(choices)) {
            @Override
            public View getView(int position, View convert, ViewGroup group) {
                View v = super.getView(position, convert, group);
                ((TextView) v).setTextColor(Ui.ACCENT);
                ((TextView) v).setTextSize(16);
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(adapter);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        parent.addView(s);
        return s;
    }

    private Switch toggle(LinearLayout parent, int label, int note, boolean on) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setTextColor(Ui.TEXT);
        s.setChecked(on);
        s.setPadding(0, Ui.dp(this, 10), 0, 0);
        s.setThumbTintList(new android.content.res.ColorStateList(
            new int[][] {{android.R.attr.state_checked}, {}}, new int[] {Ui.ACCENT, 0xFFB0BEC5}));
        s.setTrackTintList(new android.content.res.ColorStateList(
            new int[][] {{android.R.attr.state_checked}, {}}, new int[] {0x88E0A526, 0x55B0BEC5}));
        parent.addView(s);
        Ui.text(this, parent, 13, Ui.MUTED).setText(note);
        return s;
    }
}
