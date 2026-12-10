package org.generalsvanguard.android;

import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** A plain-text report for bug reports: the device, its GPU, the settings and the app's recent log. */
final class Diagnostics {
    private static final int LOG_LIMIT = 120 * 1024;
    static final String EXTRA_WINDOW = "diagnostics_window";
    private static final String PREFS = "diagnostics";
    private static final String SESSION_START = "session_start";

    private Diagnostics() {
    }

    static boolean windowEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(EXTRA_WINDOW, false);
    }

    static void setWindowEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(EXTRA_WINDOW, enabled).apply();
    }

    static void startSession(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(SESSION_START, enabled ? System.currentTimeMillis() : 0L).apply();
    }

    private static Path gameLog(Context context) {
        return context.getFilesDir().toPath().resolve("Profile").resolve("generals-stderr.log");
    }

    static boolean hasSessionLog(Context context) {
        long start = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(SESSION_START, 0L);
        if (start == 0L) {
            return false;
        }
        try {
            Path file = gameLog(context);
            return Files.getLastModifiedTime(file).toMillis() >= start && Files.size(file) > 0;
        } catch (IOException ignored) {
            return false;
        }
    }

    static String gameLogTail(Context context, int limit) throws IOException {
        return readTail(gameLog(context), limit);
    }

    static void copy(Context context, int label, String text) {
        context.getSystemService(ClipboardManager.class).setPrimaryClip(
            ClipData.newPlainText(context.getString(label), text));
    }

    static String report(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("Generals Vanguard Android diagnostics\n");
        try {
            out.append("App: ").append(context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionName).append('\n');
        } catch (Exception ignored) {
            // Not fatal for a report.
        }
        out.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(" (").append(Build.DEVICE).append(")\n");
        out.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        out.append("Hardware: ").append(Build.HARDWARE);
        if (Build.VERSION.SDK_INT >= 31) {
            out.append(", SoC ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL);
        }
        out.append('\n').append("GPU: ").append(gpu()).append('\n');
        out.append("Renderer: ").append(GameSettings.useVulkan(context) ? "Vulkan / DXVK" : "OpenGL ES").append('\n');
        out.append("Frame-rate setting: ").append(GameSettings.fpsLimit(context)).append('\n');

        out.append("\n--- Options.ini ---\n");
        appendFile(out, GameSettings.optionsFile(context), 16 * 1024);

        Path profile = context.getFilesDir().toPath().resolve("Profile");
        try (Stream<Path> files = Files.walk(profile, 2)) {
            files.filter(p -> p.getFileName().toString().endsWith(".log")).forEach(p -> {
                out.append("\n--- ").append(profile.relativize(p)).append(" ---\n");
                appendFile(out, p, 48 * 1024);
            });
        } catch (IOException | RuntimeException ignored) {
            // No profile yet.
        }

        out.append("\n--- logcat ---\n");
        out.append(logcat());
        return out.toString();
    }

    /** GL_RENDERER from a throwaway GLES context: the same chip the game's Vulkan driver runs on. */
    private static String gpu() {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, null, 0, null, 0)) {
            return "unknown";
        }
        try {
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            int[] attributes = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) || count[0] == 0) {
                return "unknown";
            }
            EGLContext gl = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            EGLSurface surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            try {
                if (!EGL14.eglMakeCurrent(display, surface, surface, gl)) {
                    return "unknown";
                }
                return GLES20.glGetString(GLES20.GL_VENDOR) + " " + GLES20.glGetString(GLES20.GL_RENDERER)
                    + " / " + GLES20.glGetString(GLES20.GL_VERSION);
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(display, surface);
                EGL14.eglDestroyContext(display, gl);
            }
        } finally {
            EGL14.eglTerminate(display);
        }
    }

    private static void appendFile(StringBuilder out, Path file, int limit) {
        try {
            out.append(readTail(file, limit)).append('\n');
        } catch (IOException e) {
            out.append("(not there)\n");
        }
    }

    private static String readTail(Path file, int limit) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            long length = input.length();
            int count = (int) Math.min(length, limit);
            long omitted = length - count;
            byte[] data = new byte[count];
            input.seek(omitted);
            input.readFully(data);
            String tail = new String(data, StandardCharsets.UTF_8);
            // A bounded tail may begin in the middle of a UTF-8 character or line.
            int firstLine = tail.indexOf('\n');
            if (omitted > 0 && firstLine >= 0) {
                tail = tail.substring(firstLine + 1);
            }
            return omitted == 0 ? tail : "[... earlier log lines omitted ...]\n" + tail;
        }
    }

    /** The app's own log, both processes: an app may read the lines of its own uid. */
    private static String logcat() {
        try {
            java.lang.Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "4000")
                .redirectErrorStream(true).start();
            StringBuilder text = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(),
                    StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    text.append(line).append('\n');
                    if (text.length() > LOG_LIMIT * 2) {
                        text.delete(0, text.length() - LOG_LIMIT);
                    }
                }
            }
            p.waitFor();
            return text.length() > LOG_LIMIT ? text.substring(text.length() - LOG_LIMIT) : text.toString();
        } catch (IOException | InterruptedException e) {
            return "(logcat unavailable: " + e + ")\n";
        }
    }
}
