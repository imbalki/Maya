package app.maya;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

/**
 * Shared helper for protecting Maya's N13 activities and AlertDialogs from agent access.
 *
 * <p>Even when "Let agents tap Maya's screens" is turned on for testing, {@link Guard#offLimits}
 * blocks every node that carries {@link Ui#PROTECTED} on itself or an ancestor. Because an
 * {@link AlertDialog}'s action buttons sit outside its custom body in a separate dialog window,
 * protecting only the body leaves those buttons tappable by an agent.
 *
 * <p>This helper reuses {@link Ui#protect(View)} when no delegate is attached, and wraps any
 * existing {@link View.AccessibilityDelegate} otherwise so TalkBack semantics, labels, roles and
 * actions remain intact while only adding the private {@link Ui#PROTECTED} node extra that
 * {@link Guard#offLimits} reads.
 */
final class MayaProtectedDialog {
    private MayaProtectedDialog() {
    }

    /**
     * Marks a view (and, via {@link Guard#offLimits} ancestor checks, its descendants) as
     * off-limits to agents without altering TalkBack behavior or clobbering an existing delegate.
     */
    static <T extends View> T protect(T view) {
        if (view == null) return null;
        final View.AccessibilityDelegate prev = view.getAccessibilityDelegate();
        if (prev == null) {
            return Ui.protect(view);
        }
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void sendAccessibilityEvent(View host, int eventType) {
                prev.sendAccessibilityEvent(host, eventType);
            }

            @Override
            public void sendAccessibilityEventUnchecked(View host, AccessibilityEvent event) {
                prev.sendAccessibilityEventUnchecked(host, event);
            }

            @Override
            public boolean dispatchPopulateAccessibilityEvent(View host, AccessibilityEvent event) {
                return prev.dispatchPopulateAccessibilityEvent(host, event);
            }

            @Override
            public void onPopulateAccessibilityEvent(View host, AccessibilityEvent event) {
                prev.onPopulateAccessibilityEvent(host, event);
            }

            @Override
            public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
                prev.onInitializeAccessibilityEvent(host, event);
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                prev.onInitializeAccessibilityNodeInfo(host, info);
                info.getExtras().putBoolean(Ui.PROTECTED, true);
            }

            @Override
            public void addExtraDataToAccessibilityNodeInfo(View host, AccessibilityNodeInfo info,
                                                            String extraDataKey, Bundle arguments) {
                prev.addExtraDataToAccessibilityNodeInfo(host, info, extraDataKey, arguments);
            }

            @Override
            public boolean onRequestSendAccessibilityEvent(ViewGroup host, View child,
                                                           AccessibilityEvent event) {
                return prev.onRequestSendAccessibilityEvent(host, child, event);
            }

            @Override
            public AccessibilityNodeProvider getAccessibilityNodeProvider(View host) {
                return prev.getAccessibilityNodeProvider(host);
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                return prev.performAccessibilityAction(host, action, args);
            }
        });
        return view;
    }

    /**
     * Protects an {@link AlertDialog}'s window decor root, custom body, and all three action
     * buttons so no sibling control in the dialog window can be read or tapped by an agent.
     */
    static void protectDialog(AlertDialog dialog, View body) {
        if (body != null) protect(body);
        if (dialog == null) return;
        Window w = dialog.getWindow();
        if (w != null && w.getDecorView() != null) {
            protect(w.getDecorView());
        }
        protect(dialog.getButton(AlertDialog.BUTTON_POSITIVE));
        protect(dialog.getButton(AlertDialog.BUTTON_NEGATIVE));
        protect(dialog.getButton(AlertDialog.BUTTON_NEUTRAL));
    }

    /**
     * Shows an {@link AlertDialog} with full agent protection applied both inside
     * {@code OnShowListener} and immediately after {@link AlertDialog#show()}.
     */
    static void show(AlertDialog dialog, View body, boolean secureWindow, Runnable onShown) {
        if (dialog == null) return;
        if (body != null) protect(body);
        if (secureWindow) {
            Window w = dialog.getWindow();
            if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        final MayaLook.Style style = MayaLook.style(dialog.getContext());
        dialog.setOnShowListener(d -> {
            MayaDialog.apply(dialog, style);
            protectDialog(dialog, body);
            if (onShown != null) onShown.run();
        });
        dialog.show();
        MayaDialog.apply(dialog, style);
        if (secureWindow) {
            Window w = dialog.getWindow();
            if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        protectDialog(dialog, body);
    }
}
