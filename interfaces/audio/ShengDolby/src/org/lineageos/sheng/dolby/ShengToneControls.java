// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.animation.ValueAnimator;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Arrays;
import java.util.function.Supplier;

/** Compact style row with full-window preset and custom EQ pages. */
final class ShengToneControls {
    private static final int PAGE_HOME = 0;
    private static final int PAGE_STYLES = 1;
    private static final int PAGE_EDITOR = 2;

    private final AtmosActivity activity;
    private final AtmosApplication app;
    private final Supplier<ShengTone.State> current;
    private final LinearLayout card, row;
    private final TextView title, currentStyle;
    private boolean dolby;
    private ShengTone.State bound;
    private FrameLayout overlay;
    private FrameLayout pageBody;
    private TextView pageTitle;
    private int page = PAGE_HOME;
    private boolean closing;
    private long animationGeneration;
    private int editorPreset = Integer.MIN_VALUE;
    private int editorMin = Integer.MIN_VALUE, editorMax = Integer.MIN_VALUE;
    private int[] editorFrequencies = new int[0];
    private SeekBar[] sliders = new SeekBar[0];
    private TextView[] values = new TextView[0];
    private SeekBar tracking;
    private int touchStart;
    private android.window.OnBackInvokedCallback backCallback;
    private View contentRoot;
    private int previousAccessibilityImportance;
    private View previousFocus;

    ShengToneControls(AtmosActivity activity, LinearLayout card, AtmosApplication app,
            Supplier<ShengTone.State> current) {
        this.activity = activity;
        this.card = card;
        this.app = app;
        this.current = current;
        title = activity.text(R.string.system_eq_style, 17, true);
        currentStyle = activity.text(R.string.custom, 14, false);
        row = activity.detailRow(card, title, currentStyle, () -> {
            if (editable()) showPage(PAGE_STYLES);
        });
        card.setVisibility(View.GONE);
    }

    private android.graphics.drawable.Drawable selectable() {
        android.util.TypedValue value = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        return value.resourceId != 0 ? activity.getDrawable(value.resourceId) : null;
    }

    private boolean editable() {
        ShengTone.State latest = current.get();
        return bound != null && latest != null && bound.attachment == latest.attachment;
    }

    void bind(ShengTone.State state, boolean forDolby) {
        if (bound == state && dolby == forDolby) return;
        if (dolby != forDolby || (bound != null && state != null && bound.attachment != state.attachment)) closePage();
        dolby = forDolby;
        title.setText(dolby ? R.string.equalizer : R.string.system_eq_style);
        ShengTone.State previous = bound;
        bound = state;
        card.setVisibility(state != null || dolby ? View.VISIBLE : View.GONE);
        row.setEnabled(state != null);
        if (state == null) {
            currentStyle.setText(R.string.eq_route_unavailable);
            closePage();
            tracking = null;
            return;
        }
        String label = state.preset == -1 ? activity.getString(R.string.custom)
                : state.preset >= 0 && state.preset < state.presets.length
                        ? presetName(state.presets[state.preset]) : activity.getString(R.string.custom);
        currentStyle.setText(label);
        if (closing) return;
        if (page == PAGE_STYLES && (previous == null || previous.preset != state.preset
                || !Arrays.equals(previous.presets, state.presets))) renderStyles();
        if (page == PAGE_EDITOR) renderEditor(state);
    }

    private void showPage(int target) {
        if (!editable()) {
            closePage();
            return;
        }
        if (target == page || closing) return;
        int direction = target > page ? 1 : -1;
        boolean entering = page == PAGE_HOME;
        stopMotion();
        page = target;
        if (overlay == null) createOverlay();
        if (entering) {
            contentRoot = activity.findViewById(android.R.id.content);
            previousAccessibilityImportance = contentRoot.getImportantForAccessibility();
            previousFocus = contentRoot.findFocus();
            contentRoot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            overlay.setVisibility(View.VISIBLE);
            overlay.bringToFront();
            overlay.requestApplyInsets();
            overlay.requestFocus();
            registerBack();
        }
        tracking = null;
        if (target == PAGE_STYLES) renderStyles();
        else {
            editorPreset = Integer.MIN_VALUE; // Re-entering after the list replaced the editor views.
            renderEditor(bound);
        }
        // Bind may refresh the children during the animation. Animate their stable parent.
        if (page == target) animateBody(direction, false);
    }

    private void animateBody(int direction, boolean exiting) {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            if (exiting) closePage();
            return;
        }
        float offset = direction * activity.dp(28);
        if (pageBody.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) offset = -offset;
        final long generation = animationGeneration;
        pageBody.setTranslationX(exiting ? 0f : offset);
        pageBody.setAlpha(exiting ? 1f : 0f);
        pageBody.animate().translationX(exiting ? offset : 0f).alpha(exiting ? 0f : 1f)
                .setDuration(exiting ? 150 : 200).withEndAction(() -> {
                    if (exiting && generation == animationGeneration && closing) closePage();
                }).start();
    }

    private void leaveStyles() {
        if (closing || page != PAGE_STYLES) return;
        stopMotion();
        closing = true;
        animateBody(1, true);
    }

    private void stopMotion() {
        animationGeneration++;
        if (pageBody != null) {
            pageBody.animate().cancel();
            pageBody.setAlpha(1f);
            pageBody.setTranslationX(0f);
        }
    }

    private void createOverlay() {
        overlay = new FrameLayout(activity);
        overlay.setFocusableInTouchMode(true);
        overlay.setClickable(true);
        overlay.setOnTouchListener((view, event) -> true);
        overlay.setBackgroundColor(activity.getColor(R.color.dolby_page));
        overlay.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                int safeTypes = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                android.graphics.Insets safe = insets.getInsets(safeTypes);
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        overlay.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                    && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                navigateBack();
                return true;
            }
            return false;
        });
        LinearLayout pageRoot = new LinearLayout(activity);
        pageRoot.setOrientation(LinearLayout.VERTICAL);
        overlay.addView(pageRoot, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(activity.dp(8), 0, activity.dp(20), 0);
        pageRoot.addView(header, new LinearLayout.LayoutParams(-1, activity.dp(64)));
        TextView back = activity.text("‹", 32, false);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(activity.getString(R.string.tone_editor_back));
        back.setClickable(true);
        back.setFocusable(true);
        back.setForeground(selectable());
        back.setOnClickListener(view -> navigateBack());
        header.addView(back, new LinearLayout.LayoutParams(activity.dp(52), -1));
        pageTitle = activity.text(R.string.system_eq, 20, true);
        pageTitle.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(pageTitle, new LinearLayout.LayoutParams(0, -1, 1));
        pageBody = new FrameLayout(activity);
        pageRoot.addView(pageBody, new LinearLayout.LayoutParams(-1, 0, 1));

        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
        decor.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.setVisibility(View.GONE);
        overlay.post(overlay::requestApplyInsets);
    }

    private void renderStyles() {
        if (!editable() || pageBody == null) return;
        pageTitle.setText(title.getText());
        pageBody.removeAllViews();
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        pageBody.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout list = activity.settingsGroup(scroll);
        activity.addChoice(list, activity.getString(R.string.custom), bound.preset == -1, true, () -> {
            if (closing || page != PAGE_STYLES) return;
            if (!editable()) { closePage(); return; }
            boolean selectCustom = bound.preset != -1;
            showPage(PAGE_EDITOR);
            if (page == PAGE_EDITOR && selectCustom) app.setTonePreset(-1);
        });
        for (int i = 0; i < bound.presets.length; i++) {
            final int preset = i;
            activity.addChoice(list, presetName(bound.presets[i]), bound.preset == i, true, () -> {
                if (closing || page != PAGE_STYLES) return;
                if (!editable()) { closePage(); return; }
                app.setTonePreset(preset);
                leaveStyles();
            });
        }
    }

    private void renderEditor(ShengTone.State state) {
        if (!editable() || state == null || pageBody == null) {
            closePage();
            return;
        }
        pageTitle.setText(R.string.tone_editor_eq);
        if (editorPreset != state.preset || editorMin != state.minLevel || editorMax != state.maxLevel
                || !Arrays.equals(editorFrequencies, state.frequenciesHz)) {
            editorPreset = state.preset;
            editorMin = state.minLevel;
            editorMax = state.maxLevel;
            editorFrequencies = state.frequenciesHz.clone();
            pageBody.removeAllViews();
            ScrollView scroll = new ScrollView(activity);
            scroll.setFillViewport(true);
            pageBody.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout content = activity.settingsGroup(scroll);
            content.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
            content.setPadding(activity.dp(24), activity.dp(12), activity.dp(24), activity.dp(24));
            sliders = new SeekBar[state.frequenciesHz.length];
            values = new TextView[sliders.length];
            for (int band = 0; band < sliders.length; band++) addBand(content, band, state);
            TextView flat = activity.text(R.string.tone_editor_flat, 16, true);
            flat.setGravity(Gravity.CENTER);
            flat.setMinHeight(activity.dp(56));
            flat.setClickable(true);
            flat.setFocusable(true);
            flat.setForeground(selectable());
            LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(-1, -2);
            resetParams.topMargin = activity.dp(20);
            content.addView(flat, resetParams);
            flat.setOnClickListener(view -> { if (editable()) app.resetTone(); });
        }
        for (int i = 0; i < sliders.length; i++) {
            if (sliders[i] != tracking) {
                sliders[i].setProgress(scaleGain(state.levels[i], state, true) - state.minLevel);
                showLevel(i, state, state.levels[i]);
            }
        }
    }

    // Give the sheng speaker EQ more travel in gain around flat, where small edits start.
    // The label always shows the actual level. Invert the mapping on readback.
    private int scaleGain(int value, ShengTone.State state, boolean inverse) {
        if (dolby) return inverse ? value : state.dolbyBandLevel(value);
        if (app.getState().selectedEffect != MiSoundAudition.XIAOMI || value == 0) return value;
        int limit = value < 0 ? -state.minLevel : state.maxLevel;
        if (limit <= 0) return 0;
        double x = Math.min(1.0, (double) Math.abs(value) / limit);
        // Piecewise linear: the first quarter of travel covers half the available gain.
        double y = inverse ? (x <= 0.5 ? x / 2 : 0.25 + (x - 0.5) * 1.5)
                           : (x <= 0.25 ? 2 * x : 0.5 + (x - 0.25) * (2.0 / 3.0));
        return Integer.signum(value) * (int) Math.round(limit * y);
    }
    private void addBand(LinearLayout content, int index, ShengTone.State state) {
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, activity.dp(14), 0, 0);
        TextView frequency = activity.text(
                activity.getString(R.string.system_eq_frequency, state.frequenciesHz[index]), 17, true);
        line.addView(frequency, new LinearLayout.LayoutParams(0, -2, 1));
        values[index] = activity.text("", 15, false);
        line.addView(values[index]);
        content.addView(line);
        SeekBar bar = sliders[index] = new SeekBar(activity);
        activity.slider(bar);
        bar.setMax(state.maxLevel - state.minLevel);
        if (dolby) bar.setKeyProgressIncrement(100);
        bar.setContentDescription(frequency.getText());
        LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(-1, activity.dp(52));
        content.addView(bar, sliderParams);
        final int band = index;
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int level = scaleGain(state.minLevel + progress, state, false);
                showLevel(band, bound, level);
                if (fromUser) applyBand(band, seekBar, level);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {
                tracking = seekBar;
                touchStart = seekBar.getProgress();
            }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (tracking != seekBar) return;
                tracking = null;
                if (seekBar.getProgress() != touchStart)
                    applyBand(band, seekBar, scaleGain(state.minLevel + seekBar.getProgress(), state, false));
            }
        });
        showLevel(index, state, state.levels[index]);
        bar.setProgress(scaleGain(state.levels[index], state, true) - state.minLevel);
    }

    private void applyBand(int band, SeekBar view, int level) {
        if (editable() && page == PAGE_EDITOR
                && band < sliders.length && sliders[band] == view)
            app.setToneBand(band, level);
    }

    private void showLevel(int index, ShengTone.State state, int level) {
        if (state == null || index >= values.length) return;
        values[index].setText(activity.getString(R.string.system_eq_gain, level / 100.0));
        sliders[index].setStateDescription(values[index].getText());
    }

    private String presetName(String name) {
        if (name == null) return "";
        String key = name.trim().toLowerCase(java.util.Locale.ROOT).replace(' ', '_').replace('-', '_');
        int resource;
        switch (key) {
            case "normal": resource = R.string.eq_preset_normal; break;
            case "classical": resource = R.string.eq_preset_classical; break;
            case "dance": resource = R.string.eq_preset_dance; break;
            case "flat": resource = R.string.eq_preset_flat; break;
            case "folk": resource = R.string.eq_preset_folk; break;
            case "heavy_metal": resource = R.string.eq_preset_heavy_metal; break;
            case "hip_hop": resource = R.string.eq_preset_hip_hop; break;
            case "jazz": resource = R.string.eq_preset_jazz; break;
            case "pop": resource = R.string.eq_preset_pop; break;
            case "rock": resource = R.string.eq_preset_rock; break;
            default: return name;
        }
        return activity.getString(resource);
    }

    private void registerBack() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback == null) {
            backCallback = this::navigateBack;
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback);
        }
    }

    private void unregisterBack() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
    }

    private void navigateBack() {
        if (closing) return;
        if (page == PAGE_EDITOR && editable()) showPage(PAGE_STYLES);
        else if (page == PAGE_STYLES && editable()) leaveStyles();
        else closePage();
    }

    private void closePage() {
        stopMotion();
        closing = false;
        page = PAGE_HOME;
        tracking = null;
        editorPreset = Integer.MIN_VALUE;
        editorMin = editorMax = Integer.MIN_VALUE;
        editorFrequencies = new int[0];
        if (overlay != null) overlay.setVisibility(View.GONE);
        if (contentRoot != null) {
            contentRoot.setImportantForAccessibility(previousAccessibilityImportance);
            contentRoot = null;
            View focus = previousFocus;
            previousFocus = null;
            if (focus != null && focus.isShown()) focus.requestFocus();
        }
        unregisterBack();
    }
}
