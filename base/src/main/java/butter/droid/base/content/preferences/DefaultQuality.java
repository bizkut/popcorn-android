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

package butter.droid.base.content.preferences;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import butter.droid.base.R;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.SortUtils;

public class DefaultQuality {

    // the preferred quality until the user picks one; 1080p torrents are usually far better shared than 720p ones
    public static final String PREFERRED_DEFAULT = "1080p";

    // a torrent with fewer seeders often never starts, or stalls
    private static final int HEALTHY_SEEDS = 50;

    /**
     * The quality to play: the preferred one when enough people share it, otherwise the well-shared quality
     * closest to it (the lower of two equally close), and when none is well shared, the most shared.
     */
    public static String get(Context context, Map<String, Media.Torrent> torrents) {
        String preferred = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, PREFERRED_DEFAULT);
        if (seeds(torrents.get(preferred)) >= HEALTHY_SEEDS) {
            return preferred;
        }

        int preferredLines = lines(preferred);
        String closest = null;
        String mostShared = null;
        for (Map.Entry<String, Media.Torrent> entry : torrents.entrySet()) {
            String quality = entry.getKey();
            int seeds = seeds(entry.getValue());
            if (mostShared == null || seeds > seeds(torrents.get(mostShared))) {
                mostShared = quality;
            }
            if (seeds >= HEALTHY_SEEDS && (closest == null || isCloser(quality, closest, preferredLines))) {
                closest = quality;
            }
        }
        return closest != null ? closest : mostShared;
    }

    /**
     * @return the qualities, the one {@link #get} picks first and the others from best to worst
     */
    public static List<String> recommendedFirst(Context context, Map<String, Media.Torrent> torrents) {
        List<String> qualities = new ArrayList<>(Arrays.asList(SortUtils.sortQualities(torrents.keySet().toArray(new String[0]))));
        String recommended = get(context, torrents);
        if (recommended != null && qualities.remove(recommended)) {
            qualities.add(0, recommended);
        }
        return qualities;
    }

    /**
     * @return the quality and how many people share it, e.g. "1080p · 4,819 seeders", so a dead torrent shows
     */
    public static String describe(Context context, String quality, Media.Torrent torrent) {
        int seeds = seeds(torrent);
        if (seeds < 0) return quality;
        return context.getResources().getQuantityString(R.plurals.quality_seeders, seeds, quality, seeds);
    }

    private static boolean isCloser(String quality, String than, int preferredLines) {
        int distance = Math.abs(lines(quality) - preferredLines);
        int otherDistance = Math.abs(lines(than) - preferredLines);
        return distance < otherDistance || (distance == otherDistance && lines(quality) < lines(than));
    }

    private static int seeds(Media.Torrent torrent) {
        return torrent == null || torrent.getSeeds() == null ? -1 : torrent.getSeeds();
    }

    /**
     * @return the vertical resolution of "720p" and the like, or a large number for anything else ("3D")
     */
    private static int lines(String quality) {
        try {
            return Integer.parseInt(quality.substring(0, quality.indexOf('p')));
        } catch (RuntimeException e) {
            return 100000;
        }
    }

}
