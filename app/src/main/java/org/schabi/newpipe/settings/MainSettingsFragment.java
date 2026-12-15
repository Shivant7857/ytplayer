package org.schabi.newpipe.settings;

import android.os.Bundle;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;

import androidx.annotation.NonNull;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.util.ReleaseVersionUtil;

public class MainSettingsFragment extends BasePreferenceFragment {
    public static final boolean DEBUG = MainActivity.DEBUG;

    private SettingsActivity settingsActivity;

    @Override
    public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
        addPreferencesFromResourceRegistry();

        setHasOptionsMenu(true); // Otherwise onCreateOptionsMenu is not called

        // Check if the app is updatable
        if (!ReleaseVersionUtil.INSTANCE.isReleaseApk()) {
            final androidx.preference.Preference updatePref =
                    findPreference(getString(R.string.update_pref_screen_key));
            if (updatePref != null && updatePref.getParent() != null) {
                updatePref.getParent().removePreference(updatePref);
            }

            defaultPreferences.edit().putBoolean(getString(R.string.update_app_key), false).apply();
        }

        // Hide debug preferences in RELEASE build variant
        if (!DEBUG) {
            final androidx.preference.Preference debugPref =
                    findPreference(getString(R.string.debug_pref_screen_key));
            if (debugPref != null && debugPref.getParent() != null) {
                debugPref.getParent().removePreference(debugPref);
            }
        }

        final androidx.preference.Preference servicePref =
                findPreference("pref_service_switcher");
        if (servicePref != null) {
            final org.schabi.newpipe.extractor.StreamingService currentService =
                    org.schabi.newpipe.util.ServiceHelper.getSelectedService(requireContext());
            if (currentService != null) {
                servicePref.setSummary(currentService.getServiceInfo().getName());
            }
            servicePref.setOnPreferenceClickListener(p -> {
                final java.util.List<org.schabi.newpipe.extractor.StreamingService> services =
                        org.schabi.newpipe.extractor.ServiceList.all();
                final String[] names = new String[services.size()];
                final int selectedId =
                        org.schabi.newpipe.util.ServiceHelper.getSelectedServiceId(
                                requireContext());
                int checkedIdx = 0;
                for (int i = 0; i < services.size(); i++) {
                    names[i] = services.get(i).getServiceInfo().getName();
                    if (services.get(i).getServiceId() == selectedId) {
                        checkedIdx = i;
                    }
                }
                IosPreferenceDialogHelper.showSingleChoiceBottomSheet(
                        requireContext(),
                        "Platform / Service",
                        "Choose default streaming source",
                        names,
                        null,
                        checkedIdx,
                        "Done",
                        which -> {
                            final org.schabi.newpipe.extractor.StreamingService chosen =
                                    services.get(which);
                            org.schabi.newpipe.util.ServiceHelper.setSelectedServiceId(
                                    requireContext(), chosen.getServiceId());
                            servicePref.setSummary(chosen.getServiceInfo().getName());
                            return kotlin.Unit.INSTANCE;
                        });
                return true;
            });
        }

        final androidx.preference.Preference donatePref = findPreference("pref_donate");
        if (donatePref != null) {
            donatePref.setOnPreferenceClickListener(p -> {
                org.schabi.newpipe.util.external_communication.ShareUtils.openUrlInBrowser(
                        requireContext(), getString(R.string.donation_url));
                return true;
            });
        }
        final androidx.preference.Preference aboutPref = findPreference("pref_about");
        if (aboutPref != null) {
            aboutPref.setOnPreferenceClickListener(p -> {
                org.schabi.newpipe.util.NavigationHelper.openAbout(requireContext());
                return true;
            });
        }
    }

    @Override
    public void onCreateOptionsMenu(
            @NonNull final Menu menu,
            @NonNull final MenuInflater inflater
    ) {
        super.onCreateOptionsMenu(menu, inflater);

        // -- Link settings activity and register menu --
        settingsActivity = (SettingsActivity) getActivity();

        inflater.inflate(R.menu.menu_settings_main_fragment, menu);

        final MenuItem menuSearchItem = menu.getItem(0);

        settingsActivity.setMenuSearchItem(menuSearchItem);
        menuSearchItem.setVisible(false);

        menuSearchItem.setOnMenuItemClickListener(ev -> {
            settingsActivity.setSearchActive(true);
            return true;
        });
    }

    @Override
    public void onDestroy() {
        // Unlink activity so that we don't get memory problems
        if (settingsActivity != null) {
            settingsActivity.setMenuSearchItem(null);
            settingsActivity = null;
        }
        super.onDestroy();
    }
}
