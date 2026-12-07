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

package butter.droid.base.torrent;

import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.text.TextUtils;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

import butter.droid.base.manager.history.WatchHistory;
import butter.droid.base.utils.FileUtils;
import timber.log.Timber;

/**
 * Downloaded torrent data. What the most recently watched unfinished titles downloaded stays, so resuming them
 * starts from what's on disk; everything else goes.
 */
public final class TorrentCache {

    // unfinished titles whose data is kept
    private static final int MAX_KEPT = 3;

    private TorrentCache() {
    }

    /**
     * Deletes everything in the torrents folder except the data of the {@link #MAX_KEPT} most recent unfinished
     * titles, newest first, as long as what's kept stays within half of the space the folder could use.
     * Lists the folder now and deletes on a background thread, so a stream started meanwhile is left alone.
     */
    public static void prune(final File directory, WatchHistory history) {
        final File[] items = directory.listFiles();
        if (items == null || items.length == 0) {
            return;
        }

        long cached = 0;
        for (File item : items) {
            cached += allocatedSize(item);
        }
        // the folder could hold what's in it now plus what's free
        long budget = (cached + directory.getUsableSpace()) / 2;

        final Set<String> kept = new HashSet<>();
        long keptSize = 0;
        for (WatchHistory.Entry entry : history.getEntries()) {
            if (kept.size() == MAX_KEPT) {
                break;
            }
            if (TextUtils.isEmpty(entry.dataName)) {
                continue;
            }
            long size = allocatedSize(new File(directory, entry.dataName));
            if (size == 0 || keptSize + size > budget) {
                continue;
            }
            kept.add(entry.dataName);
            keptSize += size;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                for (File item : items) {
                    if (kept.contains(item.getName())) {
                        continue;
                    }
                    FileUtils.recursiveDelete(item);
                    if (item.exists() && !item.delete()) {
                        Timber.w("Could not delete %s", item);
                    }
                }
            }
        }, "TorrentCachePrune").start();
        Timber.i("Keeping %s (%d MB) in the torrent cache", kept, keptSize / (1024 * 1024));
    }

    /**
     * @return the bytes a file or folder takes on disk; libtorrent's files are sparse, so their length overstates it
     */
    private static long allocatedSize(File file) {
        if (file.isDirectory()) {
            long size = 0;
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    size += allocatedSize(child);
                }
            }
            return size;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return file.length();
        }
        try {
            return Os.stat(file.getPath()).st_blocks * 512;
        } catch (ErrnoException e) {
            return 0;
        }
    }
}
