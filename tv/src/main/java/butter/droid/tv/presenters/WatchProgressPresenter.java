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

package butter.droid.tv.presenters;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.BaseCardView;
import androidx.leanback.widget.ImageCardView;
import androidx.leanback.widget.Presenter;

import com.squareup.picasso.Picasso;

import butter.droid.base.manager.history.WatchHistory;
import butter.droid.tv.R;

/**
 * A card for something watched part way: its backdrop, how far it was watched as a bar under it, and what's left.
 */
public class WatchProgressPresenter extends Presenter {

    private static final int PROGRESS_MAX = 1000;

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        final int background = ContextCompat.getColor(context, R.color.default_background);
        final int selectedBackground = ContextCompat.getColor(context, R.color.primary_dark);

        ImageCardView cardView = new ImageCardView(context) {
            @Override
            public void setSelected(boolean selected) {
                setInfoAreaBackgroundColor(selected ? selectedBackground : background);
                super.setSelected(selected);
            }
        };
        cardView.setInfoVisibility(BaseCardView.CARD_REGION_VISIBLE_ALWAYS);
        cardView.setInfoAreaBackgroundColor(background);
        cardView.setFocusable(true);
        cardView.setFocusableInTouchMode(true);
        cardView.setMainImageDimensions(
                context.getResources().getDimensionPixelSize(R.dimen.resume_card_width),
                context.getResources().getDimensionPixelSize(R.dimen.resume_card_height));
        cardView.setMainImageScaleType(ImageView.ScaleType.CENTER_CROP);

        // main views of a card are stacked, so this sits right under the image
        ProgressBar progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progress.setId(R.id.watch_progress);
        progress.setIndeterminate(false);
        progress.setMax(PROGRESS_MAX);
        progress.setProgressTintList(ColorStateList.valueOf(ContextCompat.getColor(context, R.color.watch_progress)));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(context, R.color.watch_progress_track)));
        BaseCardView.LayoutParams params = new BaseCardView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.getResources().getDimensionPixelSize(R.dimen.resume_card_progress_height));
        params.viewType = BaseCardView.LayoutParams.VIEW_TYPE_MAIN;
        cardView.addView(progress, params);

        return new ViewHolder(cardView);
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        WatchHistory.Entry entry = (WatchHistory.Entry) item;
        ImageCardView cardView = (ImageCardView) viewHolder.view;
        Context context = cardView.getContext();

        cardView.setTitleText(entry.title);
        long minutesLeft = Math.max(1, (entry.duration - entry.position) / 60000);
        String left = context.getResources().getQuantityString(R.plurals.minutes_left, (int) minutesLeft, (int) minutesLeft);
        cardView.setContentText(entry.show
                ? context.getString(R.string.episode_number, entry.season, entry.episode) + " · " + left
                : left);

        ProgressBar progress = cardView.findViewById(R.id.watch_progress);
        progress.setProgress((int) (entry.position * PROGRESS_MAX / entry.duration));

        String image = TextUtils.isEmpty(entry.headerImage) ? entry.image : entry.headerImage;
        if (TextUtils.isEmpty(image)) {
            cardView.getMainImageView().setImageResource(R.drawable.placeholder_inset);
        } else {
            Picasso.get()
                    .load(image)
                    .resize(context.getResources().getDimensionPixelSize(R.dimen.resume_card_width),
                            context.getResources().getDimensionPixelSize(R.dimen.resume_card_height))
                    .centerCrop()
                    .error(R.drawable.placeholder_inset)
                    .into(cardView.getMainImageView());
        }
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        ImageCardView cardView = (ImageCardView) viewHolder.view;
        Picasso.get().cancelRequest(cardView.getMainImageView());
        cardView.setMainImage(null);
    }
}
