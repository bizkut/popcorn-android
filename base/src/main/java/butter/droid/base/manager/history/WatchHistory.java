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

package butter.droid.base.manager.history;

import android.content.Context;
import android.text.TextUtils;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Singleton;

import butter.droid.base.R;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.media.models.Show;
import butter.droid.base.torrent.StreamInfo;
import timber.log.Timber;

/**
 * Movies and episodes the user stopped watching part way, newest first, so they can be resumed where they were left.
 * A show has one entry, for the episode watched last. Kept as JSON in the app's files.
 */
@Singleton
public class WatchHistory {

    private static final String FILE_NAME = "watch_history.json";
    private static final int MAX_ENTRIES = 20;
    // shorter than this is a peek, not something to come back to
    private static final long MIN_POSITION = 30 * 1000;
    // the credits; counts as watched
    private static final double FINISHED = 0.95;

    private final File mFile;
    private final ObjectMapper mapper;
    private List<Entry> mEntries;

    @Inject
    public WatchHistory(Context context, ObjectMapper mapper) {
        mFile = new File(context.getFilesDir(), FILE_NAME);
        this.mapper = mapper;
    }

    public synchronized List<Entry> getEntries() {
        return new ArrayList<>(load());
    }

    /**
     * Records how far a stream was watched. Finished titles leave the history; a title watched for less than
     * {@link #MIN_POSITION} doesn't replace what was there.
     *
     * @param dataName the name of the stream's data in the torrents folder, or null when not known
     */
    public synchronized void update(StreamInfo info, String dataName, long position, long duration) {
        Media media = info.getMedia();
        // trailers and links opened directly have no torrent or no media to come back to
        if (media == null || TextUtils.isEmpty(media.imdbId) || TextUtils.isEmpty(info.getTorrentUrl()) || duration <= 0) {
            return;
        }

        boolean isShow = media instanceof Episode;
        String key = (isShow ? "show:" : "movie:") + media.imdbId;

        if (position >= duration * FINISHED) {
            if (removeEntry(key)) save();
            return;
        }
        if (position < MIN_POSITION) return;

        Entry entry = new Entry();
        entry.key = key;
        entry.show = isShow;
        entry.imdbId = media.imdbId;
        entry.videoId = media.videoId;
        entry.title = isShow ? info.getShowTitle() : media.title;
        entry.image = info.getImageUrl();
        entry.headerImage = info.getHeaderImageUrl();
        entry.color = info.getPaletteColor();
        if (isShow) {
            Episode episode = (Episode) media;
            entry.episodeTitle = episode.title;
            entry.season = episode.season;
            entry.episode = episode.episode;
        }
        entry.torrentUrl = info.getTorrentUrl();
        entry.torrentFile = info.getTorrentFile();
        entry.dataName = dataName;
        entry.quality = info.getQuality();
        entry.subtitleLanguage = info.getSubtitleLanguage();
        entry.position = position;
        entry.duration = duration;
        entry.watchedAt = System.currentTimeMillis();

        removeEntry(key);
        mEntries.add(0, entry);
        while (mEntries.size() > MAX_ENTRIES) {
            mEntries.remove(mEntries.size() - 1);
        }
        save();
    }

    public synchronized void remove(String key) {
        if (removeEntry(key)) save();
    }

    private boolean removeEntry(String key) {
        List<Entry> entries = load();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).key.equals(key)) {
                entries.remove(i);
                return true;
            }
        }
        return false;
    }

    private List<Entry> load() {
        if (mEntries == null) {
            mEntries = new ArrayList<>();
            if (mFile.exists()) {
                try {
                    mEntries.addAll(Arrays.asList(mapper.readValue(mFile, Entry[].class)));
                } catch (IOException e) {
                    Timber.w(e, "Couldn't read the watch history");
                }
            }
        }
        return mEntries;
    }

    private void save() {
        File partial = new File(mFile.getPath() + ".part");
        try {
            mapper.writeValue(partial, mEntries);
            if (!partial.renameTo(mFile)) {
                Timber.w("Couldn't replace %s", mFile);
            }
        } catch (IOException e) {
            Timber.w(e, "Couldn't save the watch history");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Entry {
        public String key;
        public boolean show;
        public String imdbId;
        public String videoId;
        // the movie's or show's title
        public String title;
        public String episodeTitle;
        public int season;
        public int episode;
        public String image;
        public String headerImage;
        public int color;
        public String torrentUrl;
        public String torrentFile;
        public String quality;
        public String subtitleLanguage;
        // the stream's data in the torrents folder, kept so resuming starts from it
        public String dataName;
        public long position;
        public long duration;
        public long watchedAt;

        /**
         * What a card says under the title: the episode, if any, and the time left.
         */
        @JsonIgnore
        public String describe(Context context) {
            int minutesLeft = (int) Math.max(1, (duration - position) / 60000);
            String left = context.getResources().getQuantityString(R.plurals.minutes_left, minutesLeft, minutesLeft);
            return show ? context.getString(R.string.episode_number, season, episode) + " · " + left : left;
        }

        /**
         * @return how far it was watched, from 0 to {@code max}
         */
        @JsonIgnore
        public int progress(int max) {
            return (int) (position * max / duration);
        }

        /**
         * @return the backdrop, or the poster when there's none
         */
        @JsonIgnore
        public String cardImage() {
            return TextUtils.isEmpty(headerImage) ? image : headerImage;
        }

        /**
         * What to stream to carry on watching, at {@link #position}.
         */
        @JsonIgnore
        public StreamInfo toStreamInfo() {
            if (!show) {
                Movie movie = new Movie();
                fill(movie);
                movie.isMovie = true;
                movie.title = title;
                return new StreamInfo(movie, null, torrentUrl, torrentFile, subtitleLanguage, quality);
            }

            Show parent = new Show();
            fill(parent);
            parent.title = title;

            Episode episode = new Episode();
            fill(episode);
            episode.showName = title;
            episode.title = episodeTitle;
            episode.season = season;
            episode.episode = this.episode;
            return new StreamInfo(episode, parent, torrentUrl, torrentFile, subtitleLanguage, quality);
        }

        private void fill(Media media) {
            media.imdbId = imdbId;
            media.videoId = videoId;
            media.image = image;
            media.headerImage = headerImage;
            media.color = color;
        }
    }
}
