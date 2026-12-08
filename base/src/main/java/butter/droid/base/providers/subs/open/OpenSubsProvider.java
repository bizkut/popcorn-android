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

package butter.droid.base.providers.subs.open;

import android.content.Context;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.subs.VideoRelease;
import butter.droid.base.utils.PrefUtils;
import de.timroes.axmlrpc.XMLRPCCallback;
import de.timroes.axmlrpc.XMLRPCClient;
import de.timroes.axmlrpc.XMLRPCException;
import de.timroes.axmlrpc.XMLRPCServerException;
import okhttp3.OkHttpClient;
import timber.log.Timber;

public class OpenSubsProvider extends SubsProvider {

    // over https, as the login carries the account's password hash
    static final String API_URL = "https://api.opensubtitles.org/xml-rpc";
    static final String USER_AGENT = "Popcorn Time NodeJS";//"Popcorn Time Android v1";
    // share of words a subtitle's release name has in common with the file's for them to be the same release
    private static final double SAME_RELEASE = 0.8;

    private final Context context;
    private final XMLRPCClient client;

    private final ArrayList<Long> ongoingCalls = new ArrayList<>();

    public interface LoginCallback {
        /**
         * Called on a background thread when the account works.
         */
        void onSignedIn();

        /**
         * Called on a background thread when OpenSubtitles turns the username or password down.
         */
        void onWrongCredentials();

        /**
         * Called on a background thread when OpenSubtitles couldn't be asked.
         */
        void onFailure(Exception e);
    }

    public OpenSubsProvider(Context context, OkHttpClient client, ObjectMapper mapper, XMLRPCClient xmlClient) {
        super(context, client, mapper);
        this.context = context;
        this.client = xmlClient;
    }

    /**
     * @return the form OpenSubtitles accepts a password in, and the only one it is stored in
     */
    public static String hashPassword(String password) {
        try {
            byte[] hash = MessageDigest.getInstance("MD5").digest(password.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException | UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Checks an account with OpenSubtitles without saving it.
     */
    public void checkLogin(String username, String passwordHash, final LoginCallback callback) {
        client.callAsync(new XMLRPCCallback() {
            @Override
            public void onResponse(long id, Object result) {
                if (getToken(result) != null) {
                    callback.onSignedIn();
                } else if (getStatus(result).startsWith("401")) {
                    callback.onWrongCredentials();
                } else {
                    callback.onFailure(new XMLRPCException("Login failed: " + getStatus(result)));
                }
            }

            @Override
            public void onError(long id, XMLRPCException error) {
                callback.onFailure(error);
            }

            @Override
            public void onServerError(long id, XMLRPCServerException error) {
                callback.onFailure(error);
            }
        }, "LogIn", username, passwordHash, "en", USER_AGENT);
    }

    @Override
    public void getList(final Movie movie, final Callback callback) {
        login(new XMLRPCCallback() {
            @Override
            public void onResponse(long id, Object result) {
                Map<String, Object> response = (Map<String, Object>) result;
                String token = (String) response.get("token");

                if (token != null && !token.isEmpty()) {
                    search(movie, token, new XMLRPCCallback() {
                        @Override
                        public void onResponse(long id, Object result) {
                            Map<String, Integer[]> scoreMap = new HashMap<>();
                            Map<String, String> subsMap = new HashMap<>();
                            Map<String, Object> subData = (Map<String, Object>) result;
                            if (subData != null && subData.get("data") != null && subData.get("data") instanceof Object[]) {
                                Object[] dataList = (Object[]) subData.get("data");
                                for (Object dataItem : dataList) {
                                    Map<String, String> item = (Map<String, String>) dataItem;
                                    if (!item.get("SubFormat").equals("srt")) {
                                        continue;
                                    }

                                    // imdb & year check
                                    if (Integer.parseInt(item.get("IDMovieImdb")) != Integer.parseInt(movie.imdbId.replace("tt", ""))) {
                                        continue;
                                    }
                                    if (!item.get("MovieYear").equals(movie.year)) {
                                        continue;
                                    }

                                    String url = item.get("SubDownloadLink").replace(".gz", ".srt");
                                    String lang = item.get("ISO639").replace("pb", "pt-br");
                                    int downloads = Integer.parseInt(item.get("SubDownloadsCnt"));
                                    int score = 0;

                                    if (item.get("MatchedBy").equals("tag")) {
                                        score += 50;
                                    }
                                    if (item.get("UserRank").equals("trusted")) {
                                        score += 100;
                                    }
                                    if (!subsMap.containsKey(lang)) {
                                        subsMap.put(lang, url);
                                        scoreMap.put(lang, new Integer[]{score, downloads});
                                    } else if (score > scoreMap.get(lang)[0] || (score == scoreMap.get(lang)[0] && downloads > scoreMap.get(lang)[1])) {
                                        subsMap.put(lang, url);
                                        scoreMap.put(lang, new Integer[]{score, downloads});
                                    }
                                }

                                callback.onSuccess(subsMap);
                            } else {
                                callback.onFailure(new XMLRPCException("No subs found"));
                                removeCall(id);
                            }
                        }

                        @Override
                        public void onError(long id, XMLRPCException error) {
                            callback.onFailure(error);
                            removeCall(id);
                        }

                        @Override
                        public void onServerError(long id, XMLRPCServerException error) {
                            callback.onFailure(error);
                            removeCall(id);
                        }
                    });
                } else {
                    callback.onFailure(new XMLRPCException("Token not correct"));
                }
            }

            @Override
            public void onError(long id, XMLRPCException error) {
                callback.onFailure(error);
                removeCall(id);
            }

            @Override
            public void onServerError(long id, XMLRPCServerException error) {
                callback.onFailure(error);
                removeCall(id);
            }
        });
    }

    @Override
    public void getList(final Episode episode, final Callback callback) {
        login(new XMLRPCCallback() {
            @Override
            public void onResponse(long id, Object result) {
                Map<String, Object> response = (Map<String, Object>) result;
                String token = (String) response.get("token");

                final String episodeStr = Integer.toString(episode.episode);
                final String seasonStr = Integer.toString(episode.season);

                if (token != null && !token.isEmpty()) {
                    search(episode, token, new XMLRPCCallback() {
                        @Override
                        public void onResponse(long id, Object result) {
                            Map<String, Map<String, String>> returnMap = new HashMap<>();
                            Map<String, Integer[]> scoreMap = new HashMap<>();
                            Map<String, String> episodeMap = new HashMap<>();
                            Map<String, Object> subData = (Map<String, Object>) result;
                            if (subData != null && subData.get("data") != null && subData.get("data") instanceof Object[]) {
                                Object[] dataList = (Object[]) subData.get("data");
                                for (Object dataItem : dataList) {
                                    Map<String, String> item = (Map<String, String>) dataItem;
                                    if (!item.get("SubFormat").equals("srt")) {
                                        continue;
                                    }

                                    // episode check
                                    if (Integer.parseInt(item.get("SeriesIMDBParent")) != Integer.parseInt(episode.imdbId.replace("tt", ""))) {
                                        continue;
                                    }
                                    if (!item.get("SeriesSeason").equals(seasonStr)) {
                                        continue;
                                    }
                                    if (!item.get("SeriesEpisode").equals(episodeStr)) {
                                        continue;
                                    }

                                    String url = item.get("SubDownloadLink").replace(".gz", ".srt");
                                    String lang = item.get("ISO639").replace("pb", "pt-br");
                                    int downloads = Integer.parseInt(item.get("SubDownloadsCnt"));
                                    int score = 0;

                                    if (item.get("MatchedBy").equals("tag")) {
                                        score += 50;
                                    }
                                    if (item.get("UserRank").equals("trusted")) {
                                        score += 100;
                                    }
                                    if (!episodeMap.containsKey(lang)) {
                                        episodeMap.put(lang, url);
                                        scoreMap.put(lang, new Integer[]{score, downloads});
                                    } else if (score > scoreMap.get(lang)[0] || (score == scoreMap.get(lang)[0] && downloads > scoreMap.get(lang)[1])) {
                                        episodeMap.put(lang, url);
                                        scoreMap.put(lang, new Integer[]{score, downloads});
                                    }
                                }
                                returnMap.put(episode.videoId, episodeMap);
                                callback.onSuccess(returnMap.get(episode.videoId));
                            } else {
                                callback.onFailure(new XMLRPCException("No subs found"));
                                removeCall(id);
                            }
                        }

                        @Override
                        public void onError(long id, XMLRPCException error) {
                            callback.onFailure(error);
                            removeCall(id);
                        }

                        @Override
                        public void onServerError(long id, XMLRPCServerException error) {
                            callback.onFailure(error);
                            removeCall(id);
                        }
                    });
                } else {
                    callback.onFailure(new XMLRPCException("Token not correct"));
                }
            }

            @Override
            public void onError(long id, XMLRPCException error) {
                callback.onFailure(error);
                removeCall(id);
            }

            @Override
            public void onServerError(long id, XMLRPCServerException error) {
                callback.onFailure(error);
                removeCall(id);
            }
        });
    }

    @Override
    public void findForRelease(final Media media, final String language, final VideoRelease release,
                               final ReleaseCallback callback) {
        login(new XMLRPCCallback() {
            @Override
            public void onResponse(long id, Object result) {
                removeCall(id);
                String token = getToken(result);
                if (token == null) {
                    callback.onNotFound();
                    return;
                }
                Map<String, String> byFile = new HashMap<>();
                byFile.put("moviehash", release.hash);
                byFile.put("moviebytesize", Long.toString(release.size));
                byFile.put("sublanguageid", "all");
                long callId = client.callAsync(new XMLRPCCallback() {
                    @Override
                    public void onResponse(long id, Object result) {
                        removeCall(id);
                        pickForRelease(result, media, language, release, callback);
                    }

                    @Override
                    public void onError(long id, XMLRPCException error) {
                        removeCall(id);
                        callback.onNotFound();
                    }

                    @Override
                    public void onServerError(long id, XMLRPCServerException error) {
                        removeCall(id);
                        callback.onNotFound();
                    }
                }, "SearchSubtitles", token, new Object[]{byFile, titleQuery(media)});
                synchronized (ongoingCalls) {
                    ongoingCalls.add(callId);
                }
            }

            @Override
            public void onError(long id, XMLRPCException error) {
                removeCall(id);
                callback.onNotFound();
            }

            @Override
            public void onServerError(long id, XMLRPCServerException error) {
                removeCall(id);
                callback.onNotFound();
            }
        });
    }

    /**
     * Picks, in this order: a subtitle for a release named like the file, as timings follow the release (source, cut,
     * frame rate); else one OpenSubtitles links to the file's hash, which its users teach it, so not always right
     * (Crime 101's BONE release is linked to subtitles for another release, 29 s off); else the most similar release
     * name; then trusted uploaders, then downloads.
     */
    @SuppressWarnings("unchecked")
    private static void pickForRelease(Object result, Media media, String language, VideoRelease release,
                                       ReleaseCallback callback) {
        Object data = result instanceof Map ? ((Map) result).get("data") : null;
        if (!(data instanceof Object[])) {
            callback.onNotFound();
            return;
        }
        Set<String> releaseWords = words(release.name);
        Map<String, String> best = null;
        double bestScore = -1;
        int bestDownloads = -1;
        for (Object entry : (Object[]) data) {
            Map<String, String> item = (Map<String, String>) entry;
            String lang = String.valueOf(item.get("ISO639")).replace("pb", "pt-br");
            if (!"srt".equals(item.get("SubFormat")) || !language.equals(lang) || !isFor(media, item)) {
                continue;
            }
            double similarity = similarity(releaseWords, words(item.get("MovieReleaseName") + " " + item.get("SubFileName")));
            double score = (similarity >= SAME_RELEASE ? 2000 : 0)
                    + ("moviehash".equals(item.get("MatchedBy")) ? 1000 : 0)
                    + 400 * similarity
                    + ("trusted".equals(item.get("UserRank")) ? 50 : 0);
            int downloads = parseInt(item.get("SubDownloadsCnt"));
            if (score > bestScore || (score == bestScore && downloads > bestDownloads)) {
                best = item;
                bestScore = score;
                bestDownloads = downloads;
            }
        }
        if (best == null) {
            callback.onNotFound();
        } else {
            Timber.i("Subtitle for %s: %s (matched by %s), score %.0f", release.name, best.get("MovieReleaseName"),
                    best.get("MatchedBy"), bestScore);
            callback.onFound(best.get("SubDownloadLink").replace(".gz", ".srt"));
        }
    }

    /**
     * @return whether a search result belongs to this movie, or to this episode of the show
     */
    private static boolean isFor(Media media, Map<String, String> item) {
        int imdb = parseInt(media.imdbId.replace("tt", ""));
        if (media instanceof Episode) {
            Episode episode = (Episode) media;
            return parseInt(item.get("SeriesIMDBParent")) == imdb
                    && parseInt(item.get("SeriesSeason")) == episode.season
                    && parseInt(item.get("SeriesEpisode")) == episode.episode;
        }
        return parseInt(item.get("IDMovieImdb")) == imdb;
    }

    /**
     * @return the share of the file's release words found in a subtitle's release name, from 0 to 1; words the
     * subtitle adds, as "en" or "sdh", don't count against it
     */
    private static double similarity(Set<String> file, Set<String> subtitle) {
        if (file.isEmpty()) return 0;
        Set<String> common = new HashSet<>(file);
        common.retainAll(subtitle);
        return (double) common.size() / file.size();
    }

    private static Set<String> words(String name) {
        Set<String> words = new HashSet<>();
        for (String word : String.valueOf(name).toLowerCase(Locale.US).split("[^a-z0-9]+")) {
            // "srt", "mkv" and the like say nothing about the release
            if (word.length() > 1 && !word.equals("srt") && !word.equals("mkv") && !word.equals("mp4")) {
                words.add(word);
            }
        }
        return words;
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public void cancel() {
        super.cancel();

        synchronized (ongoingCalls) {
            for (Long ongoingCall : ongoingCalls) {
                client.cancel(ongoingCall);
            }
            ongoingCalls.clear();
        }
    }

    private void removeCall(long callId) {
        synchronized (ongoingCalls) {
            ongoingCalls.remove(callId);
        }
    }

    /**
     * Login to server and get token, with the saved account if there is one
     *
     * @param callback XML RPC callback
     */
    private void login(final XMLRPCCallback callback) {
        String username = PrefUtils.get(context, Prefs.OPENSUBTITLES_USERNAME, "");
        String passwordHash = PrefUtils.get(context, Prefs.OPENSUBTITLES_PASSWORD, "");
        if (username.isEmpty()) {
            login(callback, "", "");
            return;
        }

        login(new XMLRPCCallback() {
            @Override
            public void onResponse(long id, Object result) {
                removeCall(id);
                if (getToken(result) != null) {
                    callback.onResponse(id, result);
                } else {
                    // the account stopped working, carry on without it rather than without subtitles
                    login(callback, "", "");
                }
            }

            @Override
            public void onError(long id, XMLRPCException error) {
                callback.onError(id, error);
            }

            @Override
            public void onServerError(long id, XMLRPCServerException error) {
                callback.onServerError(id, error);
            }
        }, username, passwordHash);
    }

    private void login(XMLRPCCallback callback, String username, String passwordHash) {
        long callId = client.callAsync(callback, "LogIn", username, passwordHash, "en", USER_AGENT);
        synchronized (ongoingCalls) {
            ongoingCalls.add(callId);
        }
    }

    /**
     * Searches the subtitles of a movie or an episode, in all languages.
     */
    private void search(Media media, String token, XMLRPCCallback callback) {
        long callId = client.callAsync(callback, "SearchSubtitles", token, new Object[]{titleQuery(media)});
        synchronized (ongoingCalls) {
            ongoingCalls.add(callId);
        }
    }

    /**
     * @return the search for a movie, or for one episode of a show, by its IMDb id
     */
    private static Map<String, String> titleQuery(Media media) {
        Map<String, String> option = new HashMap<>();
        option.put("imdbid", media.imdbId.replace("tt", ""));
        if (media instanceof Episode) {
            option.put("season", String.format(Locale.US, "%d", ((Episode) media).season));
            option.put("episode", String.format(Locale.US, "%d", ((Episode) media).episode));
        }
        option.put("sublanguageid", "all");
        return option;
    }

    private static String getToken(Object result) {
        if (!(result instanceof Map)) {
            return null;
        }
        Object token = ((Map) result).get("token");
        return token instanceof String && !((String) token).isEmpty() ? (String) token : null;
    }

    private static String getStatus(Object result) {
        Object status = result instanceof Map ? ((Map) result).get("status") : null;
        return status == null ? "" : status.toString();
    }

}
