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

package butter.droid.adapters;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.squareup.picasso.Picasso;

import java.util.ArrayList;
import java.util.List;

import butter.droid.R;
import butter.droid.base.manager.history.WatchHistory;

/**
 * Cards of the titles in the Recently Watched strip.
 */
public class ContinueWatchingAdapter extends RecyclerView.Adapter<ContinueWatchingAdapter.ViewHolder> {

    private static final int PROGRESS_MAX = 1000;

    public interface OnEntryClickListener {
        void onEntryClick(WatchHistory.Entry entry);
    }

    private final OnEntryClickListener mListener;
    private List<WatchHistory.Entry> mEntries = new ArrayList<>();

    public ContinueWatchingAdapter(OnEntryClickListener listener) {
        mListener = listener;
    }

    public void setEntries(List<WatchHistory.Entry> entries) {
        mEntries = entries;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.continue_watching_item, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        final WatchHistory.Entry entry = mEntries.get(position);
        holder.title.setText(entry.title);
        holder.subtitle.setText(entry.describe(holder.itemView.getContext()));
        holder.progress.setProgress(entry.progress(PROGRESS_MAX));

        Picasso.get().cancelRequest(holder.image);
        String image = entry.cardImage();
        if (TextUtils.isEmpty(image)) {
            holder.image.setImageDrawable(null);
        } else {
            Picasso.get().load(image).fit().centerCrop().into(holder.image);
        }

        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mListener.onEntryClick(entry);
            }
        });
    }

    @Override
    public int getItemCount() {
        return mEntries.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView image;
        final ProgressBar progress;
        final TextView title;
        final TextView subtitle;

        ViewHolder(View view) {
            super(view);
            image = view.findViewById(R.id.resume_image);
            progress = view.findViewById(R.id.resume_progress);
            title = view.findViewById(R.id.resume_title);
            subtitle = view.findViewById(R.id.resume_subtitle);
        }
    }
}
