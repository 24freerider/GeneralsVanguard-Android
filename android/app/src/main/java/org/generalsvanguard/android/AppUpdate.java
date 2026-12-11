package org.generalsvanguard.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.IntConsumer;
import org.json.JSONException;
import org.json.JSONObject;

/** Downloads a newer, identically signed APK for the installed edition. */
final class AppUpdate {
    private static final String REPO = "/24freerider/GeneralsVanguard-Android/";
    private static final String RAW = "https://raw.githubusercontent.com" + REPO;
    private static final int MAX_MANIFEST_BYTES = 16 * 1024;
    private static final long MAX_APK_BYTES = 512L * 1024 * 1024;
    static final String APK_MIME = "application/vnd.android.package-archive";
    static final String FILE_NAME = "Vanguard-update.apk";

    static final class Release {
        final long versionCode;
        final String versionName;
        final long size;
        final String sha256;
        final URL url;

        Release(String manifest) throws IOException {
            try {
                JSONObject data = new JSONObject(manifest);
                versionCode = data.getLong("versionCode");
                versionName = data.getString("versionName");
                size = data.getLong("size");
                sha256 = data.getString("sha256");
                url = new URL(data.getString("url"));
                if (versionCode < 1 || versionName.isEmpty() || versionName.length() > 80
                        || size < 1 || size > MAX_APK_BYTES || !sha256.matches("[a-f0-9]{64}")
                        || !isReleaseUrl(url)) {
                    throw new IOException("Invalid Android release manifest.");
                }
            } catch (JSONException | MalformedURLException error) {
                throw new IOException("Invalid Android release manifest.", error);
            }
        }
    }

    static final class VerificationException extends IOException {
        VerificationException(String message) {
            super(message);
        }
    }

    private AppUpdate() {}

    static PackageInfo installed(Context context) throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(),
            PackageManager.GET_SIGNING_CERTIFICATES);
    }

    static Release check(PackageInfo installed) throws IOException {
        String edition = OpenWorldRuntime.BUNDLED ? "openworld" : "standard";
        String signer = hex(digest().digest(signer(installed).toByteArray()));
        URL url = new URL(RAW + "refs/heads/android-updates/" + edition + "-" + signer + ".json");
        HttpURLConnection response = connect(url, false);
        try {
            if (response.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) return null;
            requireOk(response);
            try (InputStream input = response.getInputStream()) {
                ByteArrayOutputStream manifest = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (manifest.size() + count > MAX_MANIFEST_BYTES) throw new IOException("Update manifest is too large.");
                    manifest.write(buffer, 0, count);
                }
                return new Release(new String(manifest.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            response.disconnect();
        }
    }

    static Path updateFile(Context context) {
        return context.getCacheDir().toPath().resolve("app-update").resolve(FILE_NAME);
    }

    static synchronized void download(Context context, PackageInfo installed, Release release,
                                      IntConsumer progress) throws IOException {
        Path ready = updateFile(context);
        Path directory = Files.createDirectories(ready.getParent());
        Path partial = directory.resolve("pending.apk");
        Files.deleteIfExists(partial);
        if (Files.isRegularFile(ready) && Files.size(ready) == release.size) {
            try (InputStream input = Files.newInputStream(ready)) {
                copyAndVerify(input, null, release, progress);
                verifyPackage(context, installed, release, ready);
                return;
            } catch (VerificationException error) {
                Files.delete(ready);
            }
        }
        try {
            HttpURLConnection response = connect(release.url, true);
            try {
                requireOk(response);
                try (InputStream input = response.getInputStream();
                     OutputStream output = Files.newOutputStream(partial)) {
                    copyAndVerify(input, output, release, progress);
                }
            } finally {
                response.disconnect();
            }
            verifyPackage(context, installed, release, partial);
            Files.move(partial, ready, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    private static void copyAndVerify(InputStream input, OutputStream output, Release release,
                                      IntConsumer progress) throws IOException {
        MessageDigest sha256 = digest();
        byte[] buffer = new byte[64 * 1024];
        long done = 0;
        int last = -1;
        int count;
        while ((count = input.read(buffer)) != -1) {
            done += count;
            if (done > release.size) throw new VerificationException("Downloaded APK exceeds its declared size.");
            sha256.update(buffer, 0, count);
            if (output != null) output.write(buffer, 0, count);
            int percent = (int) (done * 100 / release.size);
            if (percent != last) {
                progress.accept(percent);
                last = percent;
            }
        }
        if (done != release.size || !hex(sha256.digest()).equals(release.sha256)) {
            throw new VerificationException("Downloaded APK does not match the release checksum.");
        }
    }

    private static void verifyPackage(Context context, PackageInfo installed, Release release, Path apk)
            throws VerificationException {
        PackageInfo candidate = context.getPackageManager().getPackageArchiveInfo(apk.toString(),
            PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || candidate.getLongVersionCode() != release.versionCode
                || candidate.getLongVersionCode() <= installed.getLongVersionCode()
                || !signer(installed).equals(signer(candidate))) {
            throw new VerificationException("APK package, version or signer does not match.");
        }
    }

    private static Signature signer(PackageInfo info) throws VerificationException {
        Signature[] signatures = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        if (signatures == null || signatures.length != 1) {
            throw new VerificationException("Expected one APK signing certificate.");
        }
        return signatures[0];
    }

    private static boolean isReleaseUrl(URL url) {
        String path = url.getPath();
        return secure(url) && path.endsWith(".apk")
            && (url.getHost().equals("github.com") && path.startsWith(REPO + "releases/download/")
                || url.getHost().equals("raw.githubusercontent.com") && path.startsWith(REPO + "refs/tags/"));
    }

    private static boolean secure(URL url) {
        return url.getProtocol().equals("https") && url.getUserInfo() == null
            && (url.getPort() == -1 || url.getPort() == 443);
    }

    private static HttpURLConnection connect(URL url, boolean apk) throws IOException {
        for (int attempt = 0; attempt < 5; attempt++) {
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            int status;
            try {
                status = connection.getResponseCode();
            } catch (IOException error) {
                connection.disconnect();
                throw error;
            }
            if (status < 300 || status >= 400) return connection;
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null) throw new IOException("Update server did not specify a redirect destination.");
            url = new URL(url, location);
            if (!apk || !secure(url) || !(isReleaseUrl(url)
                    || url.getHost().equals("release-assets.githubusercontent.com")
                    || url.getHost().equals("objects.githubusercontent.com"))) {
                throw new IOException("Unexpected update redirect.");
            }
        }
        throw new IOException("Too many update redirects.");
    }

    private static void requireOk(HttpURLConnection response) throws IOException {
        int status = response.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK) throw new IOException("Update server returned HTTP " + status);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    private static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        String digits = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = digits.charAt((bytes[i] & 0xFF) >>> 4);
            result[i * 2 + 1] = digits.charAt(bytes[i] & 0x0F);
        }
        return new String(result);
    }
}
