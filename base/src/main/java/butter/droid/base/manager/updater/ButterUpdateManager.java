/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Butter is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Butter. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.manager.updater;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

import javax.inject.Inject;
import javax.inject.Singleton;

import butter.droid.base.BuildConfig;
import butter.droid.base.R;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.PrefUtils;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okio.BufferedSink;
import okio.Okio;
import timber.log.Timber;

/**
 * Finds updates in the GitHub releases of the repository the app was built from. A release tagged
 * {@code <variant>-v<version>} (e.g. {@code tv-v0.4.0}) with an APK named {@code <variant>-<arm|x86>-...apk}
 * is an update when its version is higher than the installed one. The APK is downloaded into the app's cache
 * and offered to the listener, which asks the user to install it.
 */
@Singleton
public class ButterUpdateManager {

    public static final int NOTIFICATION_ID = 0x808C049;
    public static final String ANDROID_PACKAGE = "application/vnd.android.package-archive";

    public static final String LAST_UPDATE_CHECK = "update_check";
    public static final String UPDATE_FILE = "update_file";
    private static final String UPDATE_VERSION = "update_version";

    private static final long HOURS = 60 * 60 * 1000;
    private static final long UPDATE_INTERVAL = 12 * HOURS;

    private static final String RELEASES_URL = "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases?per_page=30";
    private static final String UPDATES_DIRECTORY = "updates";

    private final Context mContext;
    private final OkHttpClient mHttpClient;
    private final ObjectMapper mapper;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final String mVariant;
    private final String mInstalledVersion;

    @Nullable
    private Listener mListener;
    private boolean mChecking;
    // set by the screen that asks the user, so a declined update isn't offered again on every screen of this launch
    private boolean mOffered;

    @Inject
    public ButterUpdateManager(Context context, OkHttpClient okHttpClient, ObjectMapper objectMapper) {
        mContext = context.getApplicationContext();
        mHttpClient = okHttpClient;
        mapper = objectMapper;
        mVariant = context.getPackageName().contains("tv") ? "tv" : "mobile";

        String versionName = "0";
        try {
            versionName = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            Timber.e(e, "Couldn't read the installed version");
        }
        mInstalledVersion = versionName;

        // the update was installed, or this version is newer than it
        String downloadedVersion = PrefUtils.get(mContext, UPDATE_VERSION, "");
        if (downloadedVersion.length() > 0 && compareVersions(downloadedVersion, mInstalledVersion) <= 0) {
            forgetDownloadedUpdate();
        }
    }

    public void setListener(@Nullable Listener listener) {
        mListener = listener;
    }

    /**
     * Called once the user has been asked about the update; automatic checks don't ask again until the next launch.
     */
    public void onUpdateOffered() {
        mOffered = true;
    }

    public void checkUpdatesManually() {
        checkUpdates(true);
    }

    /**
     * @param forced checks now and tells the user the result, instead of checking at most every
     *               {@link #UPDATE_INTERVAL} when the user allows automatic updates
     */
    public void checkUpdates(boolean forced) {
        if (!forced) {
            // debug builds have another package name and signing key, so a release can't replace them
            if (BuildConfig.DEBUG) return;
            if (!PrefUtils.get(mContext, Prefs.AUTOMATIC_UPDATES, true)) return;
            if (PrefUtils.get(mContext, Prefs.WIFI_ONLY, true) && isNetworkMetered()) return;

            if (!mOffered && offerDownloadedUpdate()) return;

            if (PrefUtils.get(mContext, LAST_UPDATE_CHECK, 0L) + UPDATE_INTERVAL > System.currentTimeMillis()) return;
        }

        if (mChecking) return;
        mChecking = true;
        Timber.d("Checking for updates at %s", RELEASES_URL);
        PrefUtils.save(mContext, LAST_UPDATE_CHECK, System.currentTimeMillis());

        Request request = new Request.Builder()
                .url(RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .build();
        mHttpClient.newCall(request).enqueue(new ReleasesCallback(forced));
    }

    /**
     * The intent that asks Android to install a downloaded update.
     */
    public static Intent getInstallIntent(Context context, String updateFile) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", new File(updateFile));
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, ANDROID_PACKAGE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private class ReleasesCallback implements Callback {

        private final boolean mForced;

        ReleasesCallback(boolean forced) {
            mForced = forced;
        }

        @Override
        public void onFailure(Call call, IOException e) {
            Timber.w(e, "Couldn't check for updates");
            finishCheck(mForced ? R.string.update_check_failed : 0);
        }

        @Override
        public void onResponse(Call call, Response response) {
            try {
                if (!response.isSuccessful()) {
                    Timber.w("Couldn't check for updates: HTTP %d", response.code());
                    finishCheck(mForced ? R.string.update_check_failed : 0);
                    return;
                }

                JsonNode asset = null;
                String version = null;
                String tagPrefix = mVariant + "-v";
                // the newest first; take the first release of this app with an APK for this device
                for (JsonNode release : mapper.readTree(response.body().string())) {
                    String tag = release.path("tag_name").asText();
                    if (release.path("draft").asBoolean() || release.path("prerelease").asBoolean() || !tag.startsWith(tagPrefix)) {
                        continue;
                    }
                    asset = findApk(release);
                    if (asset != null) {
                        version = tag.substring(tagPrefix.length());
                        break;
                    }
                }
                Timber.d("Newest %s release for this device: %s, installed %s", mVariant, version, mInstalledVersion);

                if (asset == null || compareVersions(version, mInstalledVersion) <= 0) {
                    finishCheck(mForced ? R.string.no_update : 0);
                    return;
                }

                String updateFile = PrefUtils.get(mContext, UPDATE_FILE, "");
                if (!version.equals(PrefUtils.get(mContext, UPDATE_VERSION, "")) || !new File(updateFile).exists()) {
                    updateFile = download(asset);
                    PrefUtils.getPrefs(mContext).edit()
                            .putString(UPDATE_FILE, updateFile)
                            .putString(UPDATE_VERSION, version)
                            .apply();
                }

                finishCheck(0);
                offer(updateFile);
            } catch (Exception e) {
                Timber.w(e, "Couldn't download the update");
                finishCheck(mForced ? R.string.update_check_failed : 0);
            } finally {
                response.close();
            }
        }
    }

    @Nullable
    private JsonNode findApk(JsonNode release) {
        String abi = Build.SUPPORTED_ABIS[0].toLowerCase(Locale.US);
        String namePrefix = mVariant + "-" + (abi.contains("x86") ? "x86" : "arm") + "-";
        for (JsonNode asset : release.path("assets")) {
            String name = asset.path("name").asText();
            if (name.startsWith(namePrefix) && name.endsWith(".apk")) {
                return asset;
            }
        }
        return null;
    }

    private String download(JsonNode asset) throws IOException {
        File directory = new File(mContext.getCacheDir(), UPDATES_DIRECTORY);
        // only one update is kept
        File[] old = directory.listFiles();
        if (old != null) {
            for (File file : old) {
                file.delete();
            }
        }
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Couldn't create " + directory);
        }

        Request request = new Request.Builder().url(asset.path("browser_download_url").asText()).build();
        Response response = mHttpClient.newCall(request).execute();
        try {
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code() + " downloading the update");
            }
            File partial = new File(directory, asset.path("name").asText() + ".part");
            BufferedSink sink = Okio.buffer(Okio.sink(partial));
            try {
                sink.writeAll(response.body().source());
            } finally {
                sink.close();
            }
            File apk = new File(directory, asset.path("name").asText());
            if (!partial.renameTo(apk)) {
                throw new IOException("Couldn't move the update to " + apk);
            }
            return apk.getAbsolutePath();
        } finally {
            response.close();
        }
    }

    private boolean offerDownloadedUpdate() {
        String updateFile = PrefUtils.get(mContext, UPDATE_FILE, "");
        if (updateFile.length() == 0) return false;
        if (!new File(updateFile).exists()) {
            forgetDownloadedUpdate();
            return false;
        }
        offer(updateFile);
        return true;
    }

    private void offer(final String updateFile) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mListener != null) mListener.updateAvailable(updateFile);
            }
        });
    }

    private void finishCheck(final int message) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mChecking = false;
                if (message != 0) Toast.makeText(mContext, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void forgetDownloadedUpdate() {
        String updateFile = PrefUtils.get(mContext, UPDATE_FILE, "");
        if (updateFile.length() > 0) new File(updateFile).delete();
        PrefUtils.remove(mContext, UPDATE_FILE);
        PrefUtils.remove(mContext, UPDATE_VERSION);
    }

    private boolean isNetworkMetered() {
        ConnectivityManager connectivityManager = (ConnectivityManager) mContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        return connectivityManager == null || connectivityManager.isActiveNetworkMetered();
    }

    /**
     * Compares the leading dotted numbers of two versions, so "0.3.9#local" is 0.3.9.
     */
    static int compareVersions(String a, String b) {
        String[] left = leadingVersion(a).split("\\.");
        String[] right = leadingVersion(b).split("\\.");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int l = i < left.length && left[i].length() > 0 ? Integer.parseInt(left[i]) : 0;
            int r = i < right.length && right[i].length() > 0 ? Integer.parseInt(right[i]) : 0;
            if (l != r) return l < r ? -1 : 1;
        }
        return 0;
    }

    private static String leadingVersion(String version) {
        int end = 0;
        while (end < version.length() && (Character.isDigit(version.charAt(end)) || version.charAt(end) == '.')) {
            end++;
        }
        return version.substring(0, end);
    }

    public interface Listener {
        void updateAvailable(String fileName);
    }

}
