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

package butter.droid.base.subs;

import androidx.annotation.Nullable;

import com.github.se_bastiaan.torrentstream.Torrent;

import org.libtorrent4j.FileStorage;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Locale;

import timber.log.Timber;

/**
 * The exact video file being streamed, as OpenSubtitles identifies it: its hash and size, and the release name.
 * Subtitles made for the same file are timed for it.
 */
public final class VideoRelease {

    // OpenSubtitles hashes the first and the last 64 KB
    private static final int HASH_CHUNK = 64 * 1024;

    public final String hash;
    public final long size;
    /** The video file's and the torrent's names, which carry the release (source, group, frame rate). */
    public final String name;

    VideoRelease(String hash, long size, String name) {
        this.hash = hash;
        this.size = size;
        this.name = name;
    }

    /**
     * @return the release of the torrent's video, or null when its start and end aren't downloaded yet
     */
    @Nullable
    public static VideoRelease of(@Nullable Torrent torrent) {
        if (torrent == null || torrent.getTorrentHandle() == null || torrent.getTorrentHandle().torrentFile() == null) {
            Timber.i("No torrent to find the subtitles' release by");
            return null;
        }
        File video = torrent.getVideoFile();
        long size = fileSize(torrent, video);
        if (size < HASH_CHUNK * 2) {
            Timber.i("Couldn't size %s for its subtitles", video);
            return null;
        }
        // the stream downloads the start and the end first, but only read what's there
        if (!torrent.hasBytes(0) || !torrent.hasBytes(HASH_CHUNK - 1)
                || !torrent.hasBytes(size - HASH_CHUNK) || !torrent.hasBytes(size - 1)) {
            Timber.i("The start or end of %s isn't downloaded yet", video);
            return null;
        }
        try {
            String name = video.getName() + " " + torrent.getSaveLocation().getName();
            return new VideoRelease(hash(video, size), size, name);
        } catch (IOException e) {
            Timber.w(e, "Couldn't hash %s", video);
            return null;
        }
    }

    private static long fileSize(Torrent torrent, File video) {
        FileStorage files = torrent.getTorrentHandle().torrentFile().files();
        String savePath = torrent.getTorrentHandle().savePath();
        for (int i = 0; i < files.numFiles(); i++) {
            if (new File(savePath, files.filePath(i)).equals(video)) {
                return files.fileSize(i);
            }
        }
        return -1;
    }

    /**
     * OpenSubtitles' hash: the size plus the first and last 64 KB read as little-endian 64-bit numbers, overflowing.
     */
    static String hash(File file, long size) throws IOException {
        long hash = size;
        byte[] chunk = new byte[HASH_CHUNK];
        RandomAccessFile in = new RandomAccessFile(file, "r");
        try {
            in.readFully(chunk);
            hash += sum(chunk);
            in.seek(size - HASH_CHUNK);
            in.readFully(chunk);
            hash += sum(chunk);
        } finally {
            in.close();
        }
        return String.format(Locale.US, "%016x", hash);
    }

    private static long sum(byte[] chunk) {
        long sum = 0;
        for (int i = 0; i < chunk.length; i += 8) {
            long value = 0;
            for (int b = 7; b >= 0; b--) {
                value = (value << 8) | (chunk[i + b] & 0xff);
            }
            sum += value;
        }
        return sum;
    }
}
