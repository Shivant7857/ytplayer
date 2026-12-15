package org.schabi.newpipe.settings;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.util.ThemeHelper;

import java.util.Objects;

public abstract class BasePreferenceFragment extends PreferenceFragmentCompat {
    protected final String TAG = getClass().getSimpleName() + "@" + Integer.toHexString(hashCode());
    protected static final boolean DEBUG = MainActivity.DEBUG;

    SharedPreferences defaultPreferences;

    @Override
    public void onCreate(@Nullable final Bundle savedInstanceState) {
        defaultPreferences = PreferenceManager.getDefaultSharedPreferences(requireActivity());
        super.onCreate(savedInstanceState);
    }

    protected void addPreferencesFromResourceRegistry() {
        addPreferencesFromResource(
                SettingsResourceRegistry.getInstance().getPreferencesResId(this.getClass()));
    }

    @Override
    public void onViewCreated(@NonNull final View rootView,
                              @Nullable final Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);
        setDivider(null);
        final int bgColor = SettingsActivity.resolveSettingsScreenBg(requireContext());
        rootView.setBackgroundColor(bgColor);
        if (getListView() != null) {
            getListView().setBackgroundColor(bgColor);
            getListView().setClipToPadding(false);
            getListView().setPadding(0, 0, 0,
                    org.schabi.newpipe.util.DeviceUtils.dpToPx(24, requireContext()));
        }
        final CharSequence screenTitle = getPreferenceScreen().getTitle();
        ThemeHelper.setTitleToAppCompatActivity(getActivity(), screenTitle);
        if (getActivity() != null && screenTitle != null) {
            getActivity().setTitle(screenTitle);
        }
    }

    @NonNull
    @Override
    protected androidx.recyclerview.widget.RecyclerView.Adapter<?> onCreateAdapter(
            @NonNull final androidx.preference.PreferenceScreen preferenceScreen) {
        return new IosPreferenceGroupAdapter(preferenceScreen);
    }

    @Override
    public void onDisplayPreferenceDialog(@NonNull final Preference preference) {
        if (getContext() != null
                && IosPreferenceDialogHelper.showIfSupported(requireContext(), preference)) {
            return;
        }
        super.onDisplayPreferenceDialog(preference);
    }

    @Override
    public void onResume() {
        super.onResume();
        final CharSequence screenTitle = getPreferenceScreen().getTitle();
        ThemeHelper.setTitleToAppCompatActivity(getActivity(), screenTitle);
        if (getActivity() != null && screenTitle != null) {
            getActivity().setTitle(screenTitle);
        }
    }

    @NonNull
    public final <T extends Preference> T requirePreference(@StringRes final int resId) {
        final T preference = findPreference(getString(resId));
        Objects.requireNonNull(preference);
        return preference;
    }
}
