// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toolbar;

public final class AtmosActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final int[] modes = {0, 1, 2, 8};
    private final int[] modeLabels = {R.string.dynamic, R.string.movie, R.string.music, R.string.voice};
    private AtmosApplication controller;
    private MonetSwitch dialog;
    private static final int[] EFFECT_TITLES = {R.string.effect_off, R.string.effect_xiaomi,
            R.string.effect_harman, R.string.app_name, R.string.effect_oreality, R.string.effect_histen, R.string.effect_viper, R.string.effect_bose};
    private TextView effectValue;
    private android.app.Dialog selectionPage;
    private android.app.Dialog effectPicker;
    private int pickerHint, pickerHarmanHint, pickerHistenHint, pickerViperHint, pickerBoseHint, pickerSelection;
    private HistenStatus pickerHistenStatus;
    private int checkedEffect = MiSoundAudition.UNKNOWN;
    private TextView listenStatus;
    private MiSoundAudition audition;
    private TextView toneValue, amountValue;
    private SeekBar amount;
    private Button reset;
    private LinearLayout sceneRow, toneRow, tuningRow, tuningCard;
    private android.app.Dialog tuningPage, profilePage;
    private int shownProfile = -1;
    private AlertDialog resetPrompt;
    private ShengToneControls systemTone;
    private boolean updating, dragging;
    private int accent, onAccent, surface, background, secondary, primary, outline, tonal, onTonal;
    private long seen = -1;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (checkedEffect == MiSoundAudition.XIAOMI) controller.refreshSpeakerScene();
            audition.refreshBoseAvailability();
            if (!dragging && (seen != controller.getState().version
                    || (checkedEffect == MiSoundAudition.BOSE && shownBoseProgram != currentBoseProgram()))) update();
            if (effectPicker != null && effectPicker.isShowing()
                    && (pickerHint != controller.oRealityRouteHint() || pickerHistenHint != controller.histenRouteHint()
                        || pickerHarmanHint != controller.harmanRouteHint() || pickerViperHint != controller.viperRouteHint() || pickerBoseHint != controller.boseAvailabilityHint()
                        || pickerHistenStatus != controller.getState().histen || pickerSelection != checkedEffect)) {
                effectPicker.dismiss();
                showEffects();
            }
            handler.postDelayed(this, 400);
        }
    };
    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout;
    }
    private GradientDrawable shape(int fill) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(fill); drawable.setCornerRadius(dp(24)); return drawable;
    }
    private int disabled(int value) { return blend(surface, value, .38f); }
    private int blend(int a, int b, float fraction) {
        return 0xff000000 | (Math.round(((a >> 16)&255)*(1-fraction)+((b >> 16)&255)*fraction)<<16)
                | (Math.round(((a >> 8)&255)*(1-fraction)+((b >> 8)&255)*fraction)<<8)
                | Math.round((a&255)*(1-fraction)+(b&255)*fraction);
    }
    private ColorStateList colors(int enabled) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{disabled(enabled),enabled});
    }
    void roundedButton(Button button) {
        button.setAllCaps(false); button.setTextColor(colors(onTonal));
        button.setTextSize(16); button.setMinHeight(dp(52));
        button.setBackgroundTintList(null);
        StateListDrawable fills = new StateListDrawable();
        fills.addState(new int[]{-android.R.attr.state_enabled},shape(blend(surface,primary,.12f)));
        fills.addState(new int[]{},shape(tonal));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf((accent&0xffffff)|0x20000000),fills,shape(0xffffffff)));
        button.setPadding(dp(20),dp(8),dp(20),dp(8));
    }
    void slider(SeekBar bar) {
        LayerDrawable track = new LayerDrawable(new android.graphics.drawable.Drawable[]{
                shape(tonal), new ClipDrawable(shape(accent),Gravity.START,ClipDrawable.HORIZONTAL)});
        track.setId(0,android.R.id.background); track.setId(1,android.R.id.progress);
        for (int i=0;i<2;i++) {track.setLayerHeight(i,dp(10));track.setLayerGravity(i,Gravity.CENTER_VERTICAL);}
        bar.setProgressDrawable(track);
        GradientDrawable handle = shape(accent); handle.setSize(dp(4),dp(36));
        handle.setCornerRadius(dp(2)); bar.setThumb(handle); bar.setThumbOffset(dp(2));
        bar.setThumbTintList(colors(accent));
        bar.setProgressTintList(colors(accent));
        bar.setProgressBackgroundTintList(colors(tonal));
        bar.setMinHeight(dp(48)); bar.setSplitTrack(false);
    }
    private LinearLayout sceneCard;
    private TextView sceneLabel, sceneValue;
    private android.app.Dialog curePresets;
    private ViperCure.Selection shownCure;
    private static final int[] CURE_PRESETS = {R.string.cure_preset_one, R.string.cure_preset_two, R.string.cure_preset_three};

    private void showCurePresets() {
        ViperCure.Selection displayed = shownCure;
        if (displayed == null || controller.getState().cure != displayed) return;
        String[] labels = new String[CURE_PRESETS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = getString(CURE_PRESETS[i]);
        openChoices(R.string.cure_preset, labels, displayed.strength, null, i -> controller.setCureStrength(displayed, i));
        curePresets = selectionPage;
    }

    private android.app.Dialog bosePrograms;
    private int shownBoseProgram = -1;
    // K90 Classic speaker DAP programs, in controller ID order (not separate effects).
    private static final int[] BOSE_PROGRAMS = {R.string.bose_default, R.string.bose_bass, R.string.bose_clear_voice};

    private int currentBoseProgram() {
        AtmosApplication.State state = controller.getState();
        if (checkedEffect != MiSoundAudition.BOSE || state.selectedEffect != MiSoundAudition.BOSE
                || !state.ready || state.failed || controller.boseAvailabilityHint() != 0) return -1;
        int program = controller.getBoseProgram();
        return program >= 0 && program < BOSE_PROGRAMS.length ? program : -1;
    }

    private void showBosePrograms() {
        int selected = currentBoseProgram();
        if (selected < 0) return;
        String[] labels = new String[BOSE_PROGRAMS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = getString(BOSE_PROGRAMS[i]);
        openChoices(R.string.bose_program, labels, selected, null, i -> {
            if (currentBoseProgram() >= 0) controller.setBoseProgram(i);
        });
        bosePrograms = selectionPage;
    }

    private static final int[] SCENE_IDS = {AtmosApplication.SCENE_AUTO, AtmosApplication.SCENE_MUSIC, AtmosApplication.SCENE_MOVIE};
    private static final int[] SCENE_LABELS = {R.string.scene_auto, R.string.music, R.string.movie};
    private static int sceneIndex(int id) {
        for (int i = 0; i < SCENE_IDS.length; i++) if (SCENE_IDS[i] == id) return i;
        return -1;
    }
    private void showSceneChoices() {
        int selected = sceneIndex(controller.getState().miScene);
        if (selected < 0) return;
        String[] labels = new String[SCENE_IDS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = getString(SCENE_LABELS[i]);
        openChoices(R.string.sound_mode, labels, selected, null, i -> controller.setSpeakerScene(SCENE_IDS[i]));
    }
    private void showToneDialog() {
        String[] labels = getResources().getStringArray(R.array.tone_labels);
        openChoices(R.string.dolby_tone, labels, controller.getState().ieq, null,
                index -> controller.setParameter(StockDms.IEQ, index));
    }
    TextView text(int resource, int size, boolean bold) {
        TextView view = new TextView(this); view.setText(resource); view.setTextSize(size);
        view.setTextColor(bold ? primary : secondary);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }
    TextView text(String label, int size, boolean bold) {
        TextView view = text(R.string.sound_effects_title, size, bold);
        view.setText(label);
        return view;
    }
    private LinearLayout section(LinearLayout group) {
        LinearLayout section = column();
        group.addView(section);
        return section;
    }

    LinearLayout settingsGroup(ScrollView scroll) {
        LinearLayout center = column();
        center.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        center.setPadding(dp(16), dp(8), dp(16), dp(20));
        scroll.addView(center);
        LinearLayout group = column();
        group.setBackground(shape(surface));
        group.setClipToOutline(true);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(getColor(R.color.dolby_line));
        divider.setSize(1, dp(1));
        group.setDividerDrawable(divider);
        group.setDividerPadding(dp(20));
        group.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        int width = getResources().getConfiguration().screenWidthDp;
        center.addView(group, new LinearLayout.LayoutParams(width >= 752 ? dp(720) : -1, -2));
        return group;
    }
    @Override public void onCreate(Bundle saved) {
        setTheme(R.style.ShengDolbyTheme);
        super.onCreate(saved);
        controller = (AtmosApplication) ((CompatibilityApplication) getApplication()).controller();
        accent = getColor(R.color.dolby_accent);
        primary = getColor(R.color.dolby_ink);
        secondary = getColor(R.color.dolby_summary);
        onAccent = getColor(R.color.dolby_on_accent);
        surface = getColor(R.color.dolby_group);
        background = getColor(R.color.dolby_page);
        outline = getColor(R.color.dolby_outline);
        tonal = getColor(R.color.dolby_tonal);
        onTonal = getColor(R.color.dolby_on_tonal);
        LinearLayout root = column(); root.setBackgroundColor(background);
        getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        Toolbar toolbar = new Toolbar(this); toolbar.setTitle(R.string.sound_effects_title);
        toolbar.setTitleTextColor(primary); toolbar.setNavigationIcon(R.drawable.ic_arrow_back);
        toolbar.setNavigationContentDescription(R.string.back);
        toolbar.setNavigationOnClickListener(view -> finish());
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(64)));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = settingsGroup(scroll);
        LinearLayout power = section(content);
        effectValue = text(R.string.waiting, 14, false);
        detailRow(power, text(R.string.effect_picker_label, 17, true), effectValue, this::openEffectPicker);
        drawSelection(MiSoundAudition.UNKNOWN);
        listenStatus = text(R.string.waiting, 14, false);
        listenStatus.setPaddingRelative(dp(20), 0, dp(20), dp(12));
        listenStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        power.addView(listenStatus);
        sceneCard = section(content);
        sceneLabel = text(R.string.sound_mode, 17, true);
        sceneValue = text(R.string.waiting, 14, false);
        sceneRow = detailRow(sceneCard, sceneLabel, sceneValue, () -> {
            if (checkedEffect == MiSoundAudition.DOLBY) showProfiles();
            else if (checkedEffect == MiSoundAudition.BOSE) showBosePrograms();
            else if (checkedEffect == MiSoundAudition.VIPER) showCurePresets();
            else if (checkedEffect == MiSoundAudition.XIAOMI) showSceneChoices();
        });
        createToneControls(content);
        tuningCard = section(content);
        tuningRow = detailRow(tuningCard, text(R.string.sound_tuning, 17, true), null, this::showTuning);
        setContentView(root); update();
    }

    LinearLayout detailRow(LinearLayout parent, TextView title, TextView value, Runnable action) {
        TextView arrow = text(R.string.effect_picker_next, 22, false);
        Typeface enabledTypeface = title.getTypeface();
        LinearLayout row = new LinearLayout(this) {
            @Override public void setEnabled(boolean enabled) {
                if (enabled == isEnabled()) return;
                super.setEnabled(enabled);
                setClickable(enabled);
                setFocusable(enabled);
                title.setTextColor(enabled ? primary : secondary);
                title.setTypeface(enabled ? enabledTypeface : Typeface.DEFAULT);
                arrow.setVisibility(enabled ? View.VISIBLE : View.GONE);
            }
        };
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(value == null ? 56 : 64));
        row.setPaddingRelative(dp(20), dp(8), dp(16), dp(8));
        LinearLayout labels = column();
        labels.addView(title);
        if (value != null) labels.addView(value);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow);
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setForeground(getDrawable(ripple.resourceId));
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());
        parent.addView(row);
        return row;
    }

    static int profileIndex(int id) {
        for (int i = 0; i < modes.length; i++) if (modes[i] == id) return i;
        return -1;
    }

    private void showProfiles() {
        shownProfile = controller.getState().profile;
        String[] labels = new String[modeLabels.length];
        for (int i = 0; i < labels.length; i++) labels[i] = getString(modeLabels[i]);
        openChoices(R.string.sound_mode, labels, profileIndex(shownProfile), null,
                i -> controller.setProfile(modes[i]));
        profilePage = selectionPage;
    }

    private void showTuning() {
        android.app.Dialog sheet = new android.app.Dialog(this, R.style.ShengDolbyTheme);
        tuningPage = sheet;
        LinearLayout tuning = pageContent(sheet, R.string.sound_tuning);
        tuning.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
        tuning.setPadding(dp(20), 0, dp(20), dp(16));
        toneValue = text(R.string.detailed, 14, false);
        toneRow = detailRow(tuning, text(R.string.dolby_tone, 17, true), toneValue, this::showToneDialog);
        toneRow.setPaddingRelative(0, dp(8), 0, dp(8));
        dialog = new MonetSwitch(this,false,accent,onAccent,surface,outline,colors(primary)); dialog.setText(R.string.dialog_enhancement);
        dialog.setMinHeight(dp(56)); tuning.addView(dialog, new LinearLayout.LayoutParams(-1, -2));
        dialog.setOnCheckedChangeListener((button, enabled) -> { if (!updating) controller.setParameter(StockDms.DIALOG, enabled ? 1 : 0); });
        amountValue = text(R.string.strength, 14, false); tuning.addView(amountValue);
        amount = new SeekBar(this); slider(amount); amount.setMax(16); amount.setContentDescription(getString(R.string.dialog_strength));
        tuning.addView(amount, new LinearLayout.LayoutParams(-1, dp(48)));
        amount.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                amountValue.setText(getString(R.string.strength_percent, Math.round(progress * 100f / 16)));
                if (user && !updating) controller.setParameter(StockDms.DIALOG_AMOUNT, progress);
            }
            public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            public void onStopTrackingTouch(SeekBar bar) { dragging = false; controller.setParameter(StockDms.DIALOG_AMOUNT, bar.getProgress()); }
        });
        reset = new Button(this); reset.setText(R.string.reset_profile); reset.setAllCaps(false);
        roundedButton(reset);
        tuning.addView(reset, new LinearLayout.LayoutParams(-1, dp(52)));
        reset.setOnClickListener(view -> resetPrompt = new AlertDialog.Builder(this, R.style.ShengDolbyDialogTheme).setTitle(R.string.reset_profile)
                .setMessage(R.string.reset_description).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.reset, (popup, which) -> controller.resetProfile()).show());
        sheet.setOnDismissListener(d -> {
            if (tuningPage == sheet) {
                tuningPage = null;
                dragging = false;
                if (resetPrompt != null) resetPrompt.dismiss();
                resetPrompt = null;
            }
        });
        update();
        if (tuningRow.isEnabled()) showPage(sheet);
        else tuningPage = null;
    }
    private void createToneControls(LinearLayout content) {
        LinearLayout eqCard = section(content);
        systemTone = new ShengToneControls(this, eqCard, controller, this::currentTone);
    }

    private ShengTone.State currentTone() {
        AtmosApplication.State state = controller.getState();
        if (!state.ready || state.failed || state.selectedEffect != checkedEffect || checkedEffect <= MiSoundAudition.OFF
                || checkedEffect >= EFFECT_TITLES.length) return null;
        return state.tone;
    }

    static int spatialDetailHint(String key, int routeHint, boolean baseReady) {
        if (routeHint == R.string.spatial_route) return R.string.spatial_route;
        if (routeHint != 0) return R.string.spatial_unavailable;
        if (key == null) return R.string.spatial_route;
        return baseReady ? 0 : R.string.spatial_unavailable;
    }


    private void update() {
        AtmosApplication.State state = controller.getState(); seen = state.version; updating = true;
        int scene = sceneIndex(state.miScene);
        boolean showScene = scene >= 0 && checkedEffect == MiSoundAudition.XIAOMI && state.selectedEffect == checkedEffect && state.ready;
        int boseProgram = currentBoseProgram();
        if (bosePrograms != null && (boseProgram < 0 || boseProgram != shownBoseProgram)) bosePrograms.dismiss();
        shownBoseProgram = boseProgram;
        ViperCure.Selection cure = checkedEffect == MiSoundAudition.VIPER && state.ready && !state.failed ? state.cure : null;
        if (curePresets != null && cure != shownCure) curePresets.dismiss();
        shownCure = cure;
        sceneCard.setVisibility(showScene || boseProgram >= 0 || cure != null ? View.VISIBLE : View.GONE);
        if (cure != null) {
            sceneLabel.setText(R.string.cure_preset);
            sceneValue.setText(CURE_PRESETS[cure.strength]);
        } else if (showScene || boseProgram >= 0) {
            sceneLabel.setText(showScene ? R.string.sound_mode : R.string.bose_program);
            sceneValue.setText(showScene ? SCENE_LABELS[scene] : BOSE_PROGRAMS[boseProgram]);
        }
        boolean dolbySelected = checkedEffect == MiSoundAudition.DOLBY;
        boolean controls = dolbySelected && state.selectedEffect == checkedEffect && state.active
                && state.ready && !state.failed;
        if (dolbySelected) {
            int index = profileIndex(state.profile);
            sceneCard.setVisibility(View.VISIBLE);
            sceneLabel.setText(R.string.sound_mode);
            sceneValue.setText(controls && index >= 0 ? modeLabels[index] : R.string.waiting);
        }
        sceneRow.setEnabled(!dolbySelected || controls);
        if (profilePage != null && (!controls || state.profile != shownProfile)) profilePage.dismiss();
        tuningCard.setVisibility(dolbySelected ? View.VISIBLE : View.GONE);
        tuningRow.setEnabled(controls);
        systemTone.bind(currentTone(), dolbySelected);
        if (!controls && tuningPage != null) {
            if (selectionPage != null) selectionPage.dismiss();
            tuningPage.dismiss();
        }
        if (tuningPage == null || !controls) {
            updating = false;
            return;
        }
        String[] labels = getResources().getStringArray(R.array.tone_labels);
        toneValue.setText(labels[Math.max(0, Math.min(3, state.ieq))]); toneRow.setEnabled(controls);
        dialog.setChecked(state.dialog); dialog.setEnabled(controls);
        amount.setProgress(state.dialogAmount);
        amountValue.setText(getString(R.string.strength_percent, Math.round(state.dialogAmount * 100f / 16)));
        amount.setEnabled(controls && state.dialog);
        reset.setEnabled(controls); updating = false;
    }
    private void drawSelection(int selected) {
        checkedEffect = selected;
        effectValue.setText(selected >= 0 && selected < EFFECT_TITLES.length
                ? EFFECT_TITLES[selected] : R.string.waiting);
    }

    private void openEffectPicker() {
        controller.requestBoseOfferRefresh();
        showEffects();
    }

    private void showEffects() {
        int[] order = {MiSoundAudition.DOLBY, MiSoundAudition.XIAOMI, MiSoundAudition.HARMAN,
                MiSoundAudition.VIPER, MiSoundAudition.HISTEN, MiSoundAudition.OREALITY, MiSoundAudition.BOSE, MiSoundAudition.OFF};
        String[] names = new String[order.length];
        pickerHint = controller.oRealityRouteHint();
        pickerHarmanHint = controller.harmanRouteHint();
        pickerHistenHint = controller.histenRouteHint();
        pickerViperHint = controller.viperRouteHint();
        pickerBoseHint = controller.boseAvailabilityHint();
        pickerHistenStatus = controller.getState().histen;
        pickerSelection = checkedEffect;
        int checked = -1;
        boolean[] unavailable = new boolean[order.length];
        for (int i = 0; i < order.length; i++) {
            names[i] = getString(EFFECT_TITLES[order[i]]);
            int hint = 0;
            if (order[i] == MiSoundAudition.HARMAN)
                hint = pickerHarmanHint;
            else if (order[i] == MiSoundAudition.OREALITY) hint = pickerHint;
            else if (order[i] == MiSoundAudition.HISTEN) hint = pickerHistenHint;
            else if (order[i] == MiSoundAudition.VIPER) hint = pickerViperHint;
            else if (order[i] == MiSoundAudition.BOSE) hint = pickerBoseHint;
            if (hint != 0) { unavailable[i] = true; names[i] = getString(hint, names[i]); }
            if (order[i] == MiSoundAudition.BOSE && hint != 0) continue;
            if (order[i] == checkedEffect) {
                if (order[i] == MiSoundAudition.HISTEN && pickerHistenStatus != HistenStatus.ACTIVE) {
                    if (hint == 0) names[i] = getString(R.string.histen_picker_status, names[i],
                            getString(MiSoundAudition.histenMessage(pickerHistenStatus)));
                } else { checked = i; }
            }
        }
        openChoices(R.string.select_effect, names, checked, unavailable, i -> {
            // Off can also cancel a routed effect while its saved route is temporarily unavailable.
            if (audition != null && (order[i] != checkedEffect || order[i] == MiSoundAudition.OFF))
                audition.choose(order[i]);
        });
        effectPicker = selectionPage;
    }

    private void openChoices(int title, String[] labels, int selected, boolean[] unavailable,
            java.util.function.IntConsumer onChoice) {
        android.app.Dialog sheet = new android.app.Dialog(this, R.style.ShengDolbyTheme);
        selectionPage = sheet;
        LinearLayout list = pageContent(sheet, title);
        for (int i = 0; i < labels.length; i++) {
            final int choice = i;
            addChoice(list, labels[i], i == selected, unavailable == null || !unavailable[i],
                    () -> { sheet.dismiss(); onChoice.accept(choice); });
        }
        sheet.setOnDismissListener(d -> {
            if (selectionPage == sheet) selectionPage = null;
            if (curePresets == sheet) curePresets = null;
            if (bosePrograms == sheet) bosePrograms = null;
            if (profilePage == sheet) profilePage = null;
            if (effectPicker == sheet) effectPicker = null;
        });
        showPage(sheet);
    }

    void addChoice(LinearLayout list, String label, boolean checked, boolean enabled, Runnable action) {
        CheckedTextView row = (CheckedTextView) getLayoutInflater().inflate(R.layout.dolby_choice, list, false);
        row.setText(label);
        row.setChecked(checked);
        row.setEnabled(enabled);
        if (enabled) {
            row.setFocusable(true);
            row.setOnClickListener(v -> { if (v.isAttachedToWindow()) action.run(); });
        }
        list.addView(row);
    }

    private LinearLayout pageContent(android.app.Dialog sheet, int title) {
        LinearLayout page = column();
        page.setBackgroundColor(background);
        page.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        Toolbar header = new Toolbar(this);
        header.setTitle(title);
        header.setNavigationIcon(R.drawable.ic_arrow_back);
        header.setNavigationContentDescription(R.string.back);
        header.setNavigationOnClickListener(v -> sheet.dismiss());
        page.addView(header, new LinearLayout.LayoutParams(-1, dp(64)));
        ScrollView scroll = new ScrollView(this);
        page.addView(scroll);
        LinearLayout list = settingsGroup(scroll);
        sheet.setContentView(page);
        return list;
    }

    private void showPage(android.app.Dialog sheet) {
        sheet.getWindow().setWindowAnimations(R.style.ShengPickerMotion);
        sheet.show();
        sheet.getWindow().setDecorFitsSystemWindows(false);
        sheet.getWindow().setLayout(-1, -1);
    }

    @Override public void onResume() {
        super.onResume();
        audition = new MiSoundAudition(this, controller, (selected, message) -> {
            if (selected != checkedEffect) { drawSelection(selected); update(); }
            else {
                systemTone.bind(currentTone(), checkedEffect == MiSoundAudition.DOLBY);
            }
            listenStatus.setVisibility(selected == MiSoundAudition.UNKNOWN || selected == MiSoundAudition.HISTEN
                    || ((selected == MiSoundAudition.HARMAN || selected == MiSoundAudition.OFF) && controller.harmanStatus() != 0)
                    || controller.getState().cure != null || controller.getState().failed ? View.VISIBLE : View.GONE);
            if (!message.contentEquals(listenStatus.getText())) listenStatus.setText(message);
        });
        audition.start();
        handler.post(refresh);
    }

    @Override public void onPause() {
        if (selectionPage != null) selectionPage.dismiss();
        if (tuningPage != null) tuningPage.dismiss();
        audition.dismiss();
        audition = null;
        drawSelection(MiSoundAudition.UNKNOWN);
        systemTone.bind(null, false);
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
