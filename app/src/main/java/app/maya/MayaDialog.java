package app.maya;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Window;
import android.widget.Button;
import android.widget.TextView;

/**
 * Shared palette styling for AlertDialogs opened from Maya's screens.
 *
 * <p>The app's base manifest theme is {@code Theme.DeviceDefault.NoActionBar} (dark), so a plain
 * {@code new AlertDialog.Builder(this)} draws a dark dialog even in Maya's light mode. Every
 * Maya dialog gets its theme, surface, text and action buttons from the same {@link MayaLook.Style}
 * palette in both light and dark modes.
 */
final class MayaDialog {
    private MayaDialog() {
    }

    /** Pure-Java colour set for a dialog surface, text and buttons (unit-tested for contrast). */
    static final class Colors {
        final int surface;
        final int border;
        final int title;
        final int message;
        final int positive;
        final int negative;
        final int neutral;

        Colors(int surface, int border, int title, int message, int positive, int negative, int neutral) {
            this.surface = surface;
            this.border = border;
            this.title = title;
            this.message = message;
            this.positive = positive;
            this.negative = negative;
            this.neutral = neutral;
        }
    }

    /** Returns the dialog colours derived from a Maya palette (same surface & text family). */
    static Colors colors(MayaLook.Palette p) {
        return new Colors(p.card, p.line, p.ink, p.ink, p.blue, p.sub, p.sub);
    }

    /** Matching system dialog theme resource so native widgets (inputs, cursors, ripples) match mode. */
    static int themeRes(boolean dark) {
        return dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    /** Creates an {@link AlertDialog.Builder} themed to match Maya's current light/dark mode. */
    static AlertDialog.Builder builder(Context c, MayaLook.Style s) {
        return new AlertDialog.Builder(c, themeRes(s.dark));
    }

    /** Applies Maya's dialog surface, border, title, message and button colours to a dialog. */
    static void apply(AlertDialog dialog, MayaLook.Style s) {
        if (dialog == null || s == null) return;
        Colors col = colors(s.p);
        Context c = dialog.getContext();
        Window w = dialog.getWindow();
        if (w != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(col.surface);
            bg.setCornerRadius(MayaLook.dp(c, 28));
            bg.setStroke(Math.max(1, MayaLook.dp(c, 1)), col.border);
            w.setBackgroundDrawable(bg);
        }
        int titleId = c.getResources().getIdentifier("alertTitle", "id", "android");
        if (titleId != 0) {
            TextView title = dialog.findViewById(titleId);
            if (title != null) title.setTextColor(col.title);
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) message.setTextColor(col.message);

        Button pos = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (pos != null) pos.setTextColor(col.positive);
        Button neg = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (neg != null) neg.setTextColor(col.negative);
        Button neu = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neu != null) neu.setTextColor(col.neutral);
    }

    /** Shows a dialog styled with Maya's palette both in {@code OnShowListener} and right after show. */
    static AlertDialog show(AlertDialog dialog, MayaLook.Style s) {
        return show(dialog, s, null);
    }

    /** Shows a dialog styled with Maya's palette and runs {@code onShown} once shown. */
    static AlertDialog show(AlertDialog dialog, MayaLook.Style s, Runnable onShown) {
        if (dialog == null) return null;
        dialog.setOnShowListener(d -> {
            apply(dialog, s);
            if (onShown != null) onShown.run();
        });
        dialog.show();
        apply(dialog, s);
        return dialog;
    }
}
