package br.com.passeescolar.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import br.com.passeescolar.core.PasseEngine;

import java.util.List;

final class Ui {
    static final int BG = Color.rgb(250, 246, 241);
    static final int WHITE = Color.WHITE;
    static final String APP_NAME = PasseEngine.APP_NAME;
    static final int INK = Color.rgb(52, 39, 34);
    static final int MUTED = Color.rgb(112, 92, 81);
    static final int PRIMARY = Color.rgb(109, 76, 65);
    static final int DARK = Color.rgb(78, 52, 46);
    static final int SOFT = Color.rgb(239, 235, 233);
    static final int LINE = Color.rgb(215, 204, 200);
    static final int AMBER = Color.rgb(124, 82, 16);
    static final int AMBER_BG = Color.rgb(255, 241, 214);
    static final int ERROR = Color.rgb(144, 61, 47);
    private final Activity activity;

    Ui(Activity activity) { this.activity = activity; }
    int dp(float value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    LinearLayout row() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
    LinearLayout card(int fill) {
        LinearLayout card = column();
        card.setPadding(dp(17), dp(16), dp(17), dp(16));
        card.setBackground(shape(fill, 17, fill == WHITE ? LINE : fill));
        return card;
    }
    GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (stroke != fill) background.setStroke(dp(1), stroke);
        return background;
    }
    TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(activity);
        label.setText(branded(value));
        label.setTextSize(size);
        label.setTextColor(color);
        label.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        label.setIncludeFontPadding(false);
        label.setLineSpacing(dp(3), 1f);
        return label;
    }
    static CharSequence branded(String value) {
        int start = value.indexOf(APP_NAME);
        if (start < 0) return value;
        SpannableString label = new SpannableString(value);
        label.setSpan(new ForegroundColorSpan(PRIMARY), start, start + APP_NAME.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }
    TextView eyebrow(String value) {
        TextView label = text(value, 11, MUTED, true);
        label.setLetterSpacing(.13f);
        return label;
    }
    TextView badge(String value, int fill, int color) {
        TextView label = text(value, 11, color, true);
        label.setPadding(dp(9), dp(5), dp(9), dp(5));
        label.setBackground(shape(fill, 12, fill));
        label.setGravity(Gravity.CENTER);
        return label;
    }
    Button button(String label, boolean primary, Runnable click) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(primary ? WHITE : DARK);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), dp(9), dp(13), dp(9));
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x226D4C41),
                shape(primary ? PRIMARY : WHITE, 12, primary ? PRIMARY : LINE), null));
        button.setOnClickListener(view -> click.run());
        return button;
    }
    EditText field(LinearLayout parent, String label, String hint, String value, int inputType, int max) {
        parent.addView(text(label, 13, INK, true));
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setText(value);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(16);
        input.setInputType(inputType);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        input.setMinHeight(dp(50));
        input.setPadding(dp(13), dp(9), dp(13), dp(9));
        input.setBackground(shape(WHITE, 10, LINE));
        add(parent, input, 7);
        space(parent, 15);
        return input;
    }
    EditText password(LinearLayout parent, String label) {
        return field(parent, label, "Digite a senha", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 128);
    }
    EditText number(LinearLayout parent, String label, int value) {
        return field(parent, label, "Minutos ou quantidade", Integer.toString(value), InputType.TYPE_CLASS_NUMBER, 4);
    }
    void add(LinearLayout layout, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        layout.addView(child, params);
    }
    void space(LinearLayout layout, int amount) { layout.addView(new View(activity), new LinearLayout.LayoutParams(1, dp(amount))); }
    void weight(LinearLayout layout, View child, int start) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.setMarginStart(dp(start));
        layout.addView(child, params);
    }
    void horizontalDivider(LinearLayout layout) {
        View divider = new View(activity);
        divider.setBackgroundColor(LINE);
        layout.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    static final class Option {
        final String id;
        final String label;
        Option(String id, String label) { this.id = id; this.label = label; }
    }

    final class Picker {
        private String selected;
        private final Button button;
        private final List<Option> options;
        private Runnable changed = () -> { };
        Picker(LinearLayout parent, String label, List<Option> options, String selected) {
            this.options = options;
            this.selected = selected;
            parent.addView(text(label, 13, INK, true));
            button = button(display(), false, () -> select(label));
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            add(parent, button, 7);
            space(parent, 15);
        }
        String id() { return selected; }
        void onChange(Runnable callback) { changed = callback; }
        private String display() {
            for (Option option : options) if (option.id.equals(selected)) return option.label + "  ▾";
            return "Selecione  ▾";
        }
        private void select(String title) {
            String[] names = options.stream().map(o -> o.label).toArray(String[]::new);
            if (names.length == 0) {
                new AlertDialog.Builder(activity).setTitle(title).setMessage("Nenhuma opção disponível.").setPositiveButton("OK", null).show();
                return;
            }
            new AlertDialog.Builder(activity).setTitle(title).setItems(names, (dialog, index) -> {
                selected = options.get(index).id;
                button.setText(display());
                changed.run();
            }).setNegativeButton("Cancelar", null).show();
        }
    }
}
