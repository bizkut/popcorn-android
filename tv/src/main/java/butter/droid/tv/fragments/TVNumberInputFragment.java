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

import android.os.Bundle;
import android.text.InputType;

import androidx.annotation.NonNull;
import androidx.leanback.app.GuidedStepFragment;
import androidx.leanback.widget.GuidanceStylist;
import androidx.leanback.widget.GuidedAction;

import java.util.List;

import butter.droid.tv.R;

/**
 * Types a number in, for ranges too large to pick from a list (a port, for example).
 */
public class TVNumberInputFragment extends GuidedStepFragment {

    private String mTitle;
    private int mValue;
    private int mLowLimit;
    private int mHighLimit;
    private Listener mListener;

    interface Listener {
        void onNumberEntered(int value);
    }

    public static TVNumberInputFragment newInstance(@NonNull String title, int value, int lowLimit, int highLimit, @NonNull Listener listener) {
        TVNumberInputFragment fragment = new TVNumberInputFragment();
        fragment.mTitle = title;
        fragment.mValue = value;
        fragment.mLowLimit = lowLimit;
        fragment.mHighLimit = highLimit;
        fragment.mListener = listener;
        return fragment;
    }

    @NonNull
    @Override
    public GuidanceStylist.Guidance onCreateGuidance(Bundle savedInstanceState) {
        return new GuidanceStylist.Guidance(mTitle, getString(R.string.number_input_range, mLowLimit, mHighLimit), getString(R.string.preferences), null);
    }

    @Override
    public void onCreateActions(@NonNull List<GuidedAction> actions, Bundle savedInstanceState) {
        actions.add(new GuidedAction.Builder(getActivity())
                .title(mTitle)
                .description(Integer.toString(mValue))
                .descriptionEditable(true)
                .editDescription(Integer.toString(mValue))
                .descriptionEditInputType(InputType.TYPE_CLASS_NUMBER)
                .build());
        super.onCreateActions(actions, savedInstanceState);
    }

    @Override
    public long onGuidedActionEditedAndProceed(GuidedAction action) {
        CharSequence edited = action.getEditDescription();
        String text = edited == null ? "" : edited.toString().trim();
        int value;
        try {
            value = text.isEmpty() ? mLowLimit : Integer.parseInt(text);
        } catch (NumberFormatException e) {
            // longer than an int
            value = mHighLimit + 1;
        }

        if (value < mLowLimit || value > mHighLimit) {
            action.setEditDescription(Integer.toString(mValue));
            action.setDescription(getString(R.string.number_input_range, mLowLimit, mHighLimit));
            return GuidedAction.ACTION_ID_CURRENT;
        }

        mListener.onNumberEntered(value);
        getFragmentManager().popBackStack();
        return GuidedAction.ACTION_ID_CURRENT;
    }
}
