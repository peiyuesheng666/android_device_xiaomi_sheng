// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.TextView;
import android.widget.ListView;

/** Sound effect shortcut. SystemUI routes long presses to QS_TILE_PREFERENCES. */
public final class DolbyTileService extends TileService {
    private enum Choice {
        DOLBY(MiSoundAudition.DOLBY, R.string.app_name),
        XIAOMI(MiSoundAudition.XIAOMI, R.string.effect_xiaomi),
        HARMAN(MiSoundAudition.HARMAN, R.string.effect_harman),
        VIPER(MiSoundAudition.VIPER, R.string.effect_viper),
        HISTEN(MiSoundAudition.HISTEN, R.string.effect_histen),
        OREALITY(MiSoundAudition.OREALITY, R.string.effect_oreality),
        BOSE(MiSoundAudition.BOSE, R.string.effect_bose);

        final int effect;
        final int title;

        Choice(int effect, int title) {
            this.effect = effect;
            this.title = title;
        }

        int hint(AtmosApplication controller) {
            switch (this) {
                case HARMAN: return controller.harmanRouteHint();
                case VIPER: return controller.viperRouteHint();
                case HISTEN: return controller.histenRouteHint();
                case OREALITY: return controller.oRealityRouteHint();
                case BOSE: return controller.boseAvailabilityHint();
                default: return 0;
            }
        }
    }

    private AlertDialog picker;
    private Runnable refreshPickerTheme;
    private int pickerNightMode;
    private AtmosApplication controller;

    @Override public void onCreate() {
        super.onCreate();
        controller = (AtmosApplication) ((CompatibilityApplication) getApplication()).controller();
    }

    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(getString(R.string.sound_effects_title));
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_sound_effects));
        tile.setState(controller == null ? Tile.STATE_UNAVAILABLE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (controller == null) return;
        if (isLocked()) unlockAndRun(this::showPicker);
        else showPicker();
    }

    private void showPicker() {
        if (picker != null) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.ShengDolbyDialogTheme);
        ChoiceAdapter choices = new ChoiceAdapter(builder.getContext());
        TextView title = (TextView) LayoutInflater.from(builder.getContext())
                .inflate(R.layout.dolby_picker_title, null);
        AlertDialog dialog = builder.setTitle(R.string.select_effect).setCustomTitle(title)
                .setSingleChoiceItems(choices, -1, (d, position) -> {
                    Choice choice = choices.getItem(position);
                    if (!choices.isEnabled(position)) {
                        refreshChoices(((AlertDialog) d).getListView());
                        return;
                    }
                    if (controller.getState().selectedEffect != choice.effect
                            || controller.getState().failed) {
                        controller.setSelectedEffect(choice.effect);
                    }
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        picker = dialog;
        java.util.function.Consumer<AtmosApplication.State> listener = state ->
                refreshChoices(dialog.getListView());
        dialog.setOnDismissListener(d -> {
            controller.removeListener(listener);
            refreshPickerTheme = null;
            picker = null;
        });
        showDialog(dialog);
        dialog.getListView().setDivider(null);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setAllCaps(false);
        pickerNightMode = nightMode(getResources().getConfiguration());
        refreshPickerTheme = () -> {
            // Keep the QS window attached. SystemUI revokes its token on dismissal.
            Context theme = new ContextThemeWrapper(this, R.style.ShengDolbyDialogTheme);
            dialog.getWindow().setBackgroundDrawable(theme.getDrawable(R.drawable.dolby_dialog));
            title.setTextColor(theme.getColor(R.color.dolby_ink));
            Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            cancel.setTextColor(theme.getColor(R.color.dolby_accent));
            ListView list = dialog.getListView();
            int first = list.getFirstVisiblePosition();
            int top = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
            list.setAdapter(new ChoiceAdapter(theme));
            refreshChoices(list);
            list.setSelectionFromTop(first, top - list.getPaddingTop());
        };
        controller.addListener(listener);
        refreshChoices(dialog.getListView());
    }

    private static int nightMode(Configuration config) {
        return config.uiMode & Configuration.UI_MODE_NIGHT_MASK;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        int mode = nightMode(config);
        if (picker != null && picker.isShowing() && mode != pickerNightMode) {
            pickerNightMode = mode;
            refreshPickerTheme.run();
        }
    }

    private void refreshChoices(ListView list) {
        ((ChoiceAdapter) list.getAdapter()).refresh(list);
    }

    private final class ChoiceAdapter extends ArrayAdapter<Choice> {
        ChoiceAdapter(Context context) {
            super(context, R.layout.dolby_choice, Choice.values());
        }

        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public boolean isEnabled(int position) {
            return getItem(position).hint(controller) == 0;
        }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            android.widget.CheckedTextView row = (android.widget.CheckedTextView)
                    super.getView(position, recycled, parent);
            Choice choice = getItem(position);
            int hint = choice.hint(controller);
            String title = getString(choice.title);
            AtmosApplication.State state = controller.getState();
            if (hint != 0) title = getString(hint, title);
            else if (choice == Choice.HISTEN && state.selectedEffect == choice.effect
                    && state.histen != HistenStatus.ACTIVE) {
                title = getString(R.string.histen_picker_status, title,
                        getString(MiSoundAudition.histenMessage(state.histen)));
            }
            row.setText(title);
            row.setEnabled(hint == 0);
            return row;
        }

        void refresh(ListView list) {
            AtmosApplication.State state = controller.getState();
            list.clearChoices();
            for (int i = 0; i < getCount(); i++) {
                Choice choice = getItem(i);
                if (state.ready && !state.failed && state.selectedEffect == choice.effect && isEnabled(i)
                        && (choice != Choice.HISTEN || state.histen == HistenStatus.ACTIVE)) {
                    list.setItemChecked(i, true);
                    break;
                }
            }
            notifyDataSetChanged();
        }
    }

    @Override public void onDestroy() {
        if (picker != null) picker.dismiss();
        super.onDestroy();
    }
}
