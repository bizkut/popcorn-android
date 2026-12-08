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

package butter.droid.tv.fragments;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.fragment.app.Fragment;
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter;
import androidx.leanback.widget.Action;
import androidx.leanback.widget.ClassPresenterSelector;
import androidx.leanback.widget.OnActionClickedListener;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import butter.droid.base.ButterApplication;
import butter.droid.base.content.preferences.DefaultQuality;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.provider.ProviderManager;
import butter.droid.base.manager.youtube.YouTubeManager;
import butter.droid.base.providers.media.MediaProvider;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.NetworkUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.tv.R;
import butter.droid.tv.TVButterApplication;
import butter.droid.tv.activities.TVStreamLoadingActivity;
import butter.droid.tv.activities.TVVideoPlayerActivity;
import butter.droid.tv.presenters.MovieDetailsDescriptionPresenter;

public class TVMovieDetailsFragment extends TVBaseDetailsFragment implements MediaProvider.Callback, OnActionClickedListener {

	@Inject
	ProviderManager providerManager;
	@Inject
	YouTubeManager youTubeManager;

	public static Fragment newInstance(Media media) {
		TVMovieDetailsFragment fragment = new TVMovieDetailsFragment();

		Bundle bundle = new Bundle();
		bundle.putParcelable(EXTRA_ITEM, media);

		fragment.setArguments(bundle);
		return fragment;
	}

	private Movie getMovieItem() {
		return (Movie) getMediaItem();
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		TVButterApplication.getAppContext()
				.getComponent()
				.inject(this);
	}

	@Override
	void loadDetails() {
		ArrayList<Media> mediaList = new ArrayList<>();
		mediaList.add(getMovieItem());

		providerManager.getMediaProvider(ProviderManager.PROVIDER_TYPE_MOVIE).getDetail(mediaList, 0, this);
	}

	@Override
	AbstractDetailsDescriptionPresenter getDetailPresenter() {
		return new MovieDetailsDescriptionPresenter();
	}

	@Override
	void onDetailLoaded() {
		addActions(getMovieItem());
	}

	@Override
	void addActions(Media item) {
		if (item instanceof Movie) {
			Movie movie = (Movie) item;

			String language = PrefUtils.get(getActivity(), Prefs.LOCALE, ButterApplication.getSystemLanguage());
			String content_language = PrefUtils.get(getActivity(), Prefs.CONTENT_LOCALE, language);
			String locale = LocaleUtils.toLocale(content_language).getLanguage();

			// the API may have no torrents in the content language
			Map<String, Media.Torrent> torrents = movie.torrents.get(locale);
			if (torrents == null) torrents = movie.torrents.get("en");
			if (torrents == null) torrents = movie.torrents.isEmpty() ? new HashMap<String, Media.Torrent>() : movie.torrents.values().iterator().next();
			// the best-shared watchable quality first, each with how many share it, so a dead torrent shows
			List<String> qualities = DefaultQuality.recommendedFirst(getActivity(), torrents);

			if (movie.trailer != null) {
				addAction(new TrailerAction(qualities.size() + 1, getResources().getString(R.string.watch),
						getResources().getString(R.string.trailer)));
			}

			for (int i = 0; i < qualities.size(); i++) {
				String quality = qualities.get(i);
				Media.Torrent torrent = torrents.get(quality);
				addAction(new WatchAction(i, getResources().getString(R.string.watch), quality,
						DefaultQuality.describe(getActivity(), quality, torrent), torrent));
			}
		}
	}

	@Override
	ClassPresenterSelector createPresenters(ClassPresenterSelector selector) {
		return null;
	}

	@Override
	public void onActionClicked(Action a) {
        if(a instanceof WatchAction) {
            // check for network
            if (!NetworkUtils.isNetworkConnected(getActivity())) {
                Toast.makeText(getActivity(), R.string.network_message, Toast.LENGTH_SHORT).show();
            } else {
                WatchAction action = (WatchAction) a;
                Media.Torrent torrent = action.getTorrent();
                String subtitleLanguage = PrefUtils.get(getActivity(), Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE);
                StreamInfo info = new StreamInfo(
                        getMovieItem(),
						torrent.getUrl(),
						subtitleLanguage,
                        action.getQuality());

                TVStreamLoadingActivity.startActivity(getActivity(), info);
            }
        } else if(a instanceof TrailerAction) {
            Movie movie = getMovieItem();
			if (!youTubeManager.isYouTubeUrl(movie.trailer)) {
				TVVideoPlayerActivity.startActivity(getActivity(), new StreamInfo(movie, null, null, null, null, movie.trailer));
            } else {
				// web links can go to a browser stub when the YouTube app isn't verified for youtube.com, and TVs rarely
				// have a browser; YouTube always takes vnd.youtube, but crashes on the opaque vnd.youtube:<id> form
				Uri trailer = Uri.parse(movie.trailer);
				try {
					startActivity(new Intent(Intent.ACTION_VIEW, trailer.buildUpon().scheme("vnd.youtube").build()));
				} catch (ActivityNotFoundException e) {
					startActivity(new Intent(Intent.ACTION_VIEW, trailer));
				}
            }
        }
	}

	public static class WatchAction extends androidx.leanback.widget.Action {

		private final String mQuality;
		private Media.Torrent mTorrent;

		public WatchAction(long id, CharSequence label, String quality, CharSequence label2, Media.Torrent torrent) {
			super(id, label, label2);
			this.mQuality = quality;
			this.mTorrent = torrent;
		}

		public String getQuality() {
			return mQuality;
		}

		public Media.Torrent getTorrent() {
			return mTorrent;
		}

		public void setTorrent(Media.Torrent torrent) {
			mTorrent = torrent;
		}
	}

    public static class TrailerAction extends androidx.leanback.widget.Action {

        public TrailerAction(long id, CharSequence label1, CharSequence label2) {
            super(id, label1, label2);
        }
    }
}