package app.maya;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

import static app.maya.Ui.*;

/**
 * What shows over a chat's message box from the chat's state: a rule's Check again, the card of a run Android cut
 * off, Auto waiting for a free agent, and the messages scheduled for later. The chat screen's, drawn in the bubble too.
 */
final class ChatCards {
    private ChatCards() {
    }

    /** A notification rule's chat: "Check again" has the agent look at the conversation now (see Triggers.recheck). */
    static Button recheck(Context c, Sessions.Session ses) {
        return recheck(c, ses, null);
    }

    static Button recheck(Context c, Sessions.Session ses, MayaChatStyle st) {
        Button b = st != null ? st.outlinedButton(c, c.getString(R.string.rules_recheck))
                : button(c, c.getString(R.string.rules_recheck), false);
        int h = st != null ? dp(c, 48) : dp(c, 40);
        b.setMinHeight(h);
        b.setMinimumHeight(h);
        b.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            String err = Triggers.recheck(c, ses);
            if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
        });
        return b;
    }

    /** Check again's place: as wide as its words, in the middle. */
    static LinearLayout.LayoutParams recheckParams(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 40));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.bottomMargin = dp(c, 8);
        return p;
    }

    static LinearLayout.LayoutParams recheckParams(Context c, MayaChatStyle st) {
        if (st == null) return recheckParams(c);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.bottomMargin = dp(c, 8);
        return p;
    }

    /** Android closed Maya while the chat's agent worked, a free AI check failed, a send was interrupted mid-launch, or STOP_AFTER_ACTION paused. Null when none apply. */
    static View interrupted(Context c, ChatHub hub, Sessions.Session ses) {
        return interrupted(c, hub, ses, null);
    }

    static View interrupted(Context c, ChatHub hub, Sessions.Session ses, MayaChatStyle st) {
        FreeModels.CardState state = FreeModels.CardState.choose(
                ses.running, ses.pendingFreeCheck, ses.interrupted, ses.hasPendingContinuation(),
                ses.pendingSends,
                c.getString(R.string.maya_stopped_after_action),
                c.getString(R.string.chat_interrupted, ses.brainName()),
                c.getString(R.string.maya_send_uncertain),
                c.getString(R.string.maya_unsent_kept),
                c.getString(R.string.maya_unsent_kept_many),
                c.getString(R.string.maya_save_failed),
                count -> c.getString(R.string.maya_messages_waiting, count));
        if (!state.shown()) return null;
        LinearLayout card;
        if (st != null) {
            card = st.card(c);
        } else {
            card = column(c);
            card.setBackground(rounded(c, CARD, 14));
            card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 10));
        }
        if (state.kind == FreeModels.CardState.Kind.RETRY_UNCERTAIN && !state.preview.isEmpty()) {
            TextView prev = st != null ? st.text(c, state.preview, 14f, 400, st.muted)
                    : text(c, state.preview, 13, MUTED);
            prev.setSingleLine(true);
            prev.setEllipsize(android.text.TextUtils.TruncateAt.END);
            prev.setPaddingRelative(0, 0, 0, dp(c, 6));
            card.addView(prev);
        }
        card.addView(st != null ? st.text(c, state.body, 17f, 400, st.text) : text(c, state.body, 14, TEXT));
        LinearLayout btns;
        if (st != null) {
            btns = new FitRow(c, dp(c, 10));
            btns.setGravity(Gravity.CENTER_VERTICAL);
        } else {
            btns = row(c);
        }
        btns.setPaddingRelative(0, dp(c, 10), 0, 0);
        if (state.kind == FreeModels.CardState.Kind.RETRY_UNCERTAIN) {
            final String entryId = state.entryId;
            Button dontSend = st != null ? st.outlinedButton(c, c.getString(R.string.maya_dont_send))
                    : button(c, c.getString(R.string.maya_dont_send), false);
            dontSend.setOnClickListener(v -> {
                CodexLive.stopSpeech();
                hub.dontSendUncertain(ses, entryId);
            });
            Button sendAgain = st != null ? st.mainButton(c, c.getString(R.string.maya_send_again))
                    : button(c, c.getString(R.string.maya_send_again), true);
            sendAgain.setOnClickListener(v -> {
                CodexLive.stopSpeech();
                String err = hub.sendUncertainAgain(ses, entryId);
                if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            });
            int bh = st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44);
            LinearLayout.LayoutParams dpp = new LinearLayout.LayoutParams(0, bh, 1);
            btns.addView(dontSend, dpp);
            LinearLayout.LayoutParams spp = new LinearLayout.LayoutParams(0, bh, 1);
            spp.setMarginStart(dp(c, 8));
            btns.addView(sendAgain, spp);
        } else {
            Button go = st != null ? st.mainButton(c, c.getString(state.retryAction ? R.string.maya_try_again : R.string.chat_interrupted_continue))
                    : button(c, c.getString(state.retryAction ? R.string.maya_try_again : R.string.chat_interrupted_continue), true);
            go.setOnClickListener(v -> {
                CodexLive.stopSpeech();
                String err = state.retryAction ? hub.retryPendingFreeCheck(ses) : hub.resume(ses);
                if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            });
            if (state.showDismiss) {
                Button dismiss = st != null ? st.outlinedButton(c, c.getString(R.string.chat_interrupted_dismiss))
                        : button(c, c.getString(R.string.chat_interrupted_dismiss), false);
                dismiss.setOnClickListener(v -> {
                    CodexLive.stopSpeech();
                    hub.dismissInterrupted(ses);
                });
                int bh = st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, bh, 1);
                btns.addView(dismiss, bp);
                LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, bh, 1);
                gp.setMarginStart(dp(c, 8));
                btns.addView(go, gp);
            } else {
                LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
                btns.addView(go, gp);
            }
        }
        card.addView(btns, full());
        return card;
    }

    /** A chat on Auto waiting for a free agent: when Auto last tried, and Stop waiting. Null when it doesn't wait. */
    static View autoWait(Context c, ChatHub hub, Sessions.Session ses) {
        return autoWait(c, hub, ses, null);
    }

    static View autoWait(Context c, ChatHub hub, Sessions.Session ses, MayaChatStyle st) {
        if (ses.autoWaitAt == 0 || ses.running || !Auto.applies(c, ses)) return null;
        LinearLayout card;
        if (st != null) {
            card = st.card(c);
        } else {
            card = column(c);
            card.setBackground(rounded(c, CARD, 14));
            card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 10));
        }
        String said = c.getString(R.string.auto_waiting_card);
        if (ses.autoTriedAt > 0) said += " " + c.getString(R.string.auto_last_tried,
                android.text.format.DateFormat.getTimeFormat(c).format(new java.util.Date(ses.autoTriedAt)));
        card.addView(st != null ? st.text(c, said, 17f, 400, st.text) : text(c, said, 14, TEXT));
        Button stop = st != null ? st.outlinedButton(c, c.getString(R.string.auto_stop_waiting))
                : button(c, c.getString(R.string.auto_stop_waiting), false);
        stop.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            hub.stopWaiting(ses);
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        sp.topMargin = dp(c, 10);
        card.addView(stop, sp);
        return card;
    }

    /** One line per message scheduled for later, into list: when and what (a tap on it goes to tap), and ✕ to cancel. */
    static void later(Context c, Sessions.Session ses, LinearLayout list, Consumer<Schedules.Later> tap) {
        later(c, ses, list, tap, null);
    }

    static void later(Context c, Sessions.Session ses, LinearLayout list, Consumer<Schedules.Later> tap,
                      MayaChatStyle st) {
        jobQueue(c, ses, list, st);
        for (Schedules.Later l : ses.later) {
            LinearLayout r = row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            if (st != null) {
                r.setBackground(st.outlined(c, st.card, 22, st.line, 1));
                r.setPaddingRelative(dp(c, 12), dp(c, 2), dp(c, 2), dp(c, 2));
            } else {
                r.setBackground(rounded(c, CARD, 14));
                r.setPaddingRelative(dp(c, 12), 0, dp(c, 2), 0);
            }
            r.addView(icon(c, R.drawable.ms_schedule, st != null ? st.accentText : ACCENT_TEXT, 18));
            TextView t = st != null
                    ? st.text(c, c.getString(R.string.later_item, Schedules.when(c, l.at), l.text.replace('\n', ' ')),
                    14f, 400, st.text)
                    : text(c, c.getString(R.string.later_item, Schedules.when(c, l.at), l.text.replace('\n', ' ')), 13, TEXT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPaddingRelative(dp(c, 8), 0, dp(c, 4), 0);
            t.setOnClickListener(v -> tap.accept(l));
            r.addView(t, weight1());
            ImageButton x = st != null
                    ? st.iconButton(c, R.drawable.ms_close, c.getString(R.string.later_cancel), st.muted)
                    : iconButton(c, R.drawable.ms_close, c.getString(R.string.later_cancel), MUTED);
            x.setOnClickListener(v -> Schedules.cancelLater(c, ses, l.id));
            int xh = st != null ? dp(c, 48) : dp(c, 40);
            r.addView(x, new LinearLayout.LayoutParams(xh, xh));
            LinearLayout.LayoutParams rp = full();
            rp.bottomMargin = dp(c, 6);
            list.addView(r, rp);
        }
    }

    /**
     * One live block showing the chat's saved waiting list: items in order with Remove, Change/After for unclear
     * ones while their job runs (Remove/Do it once it ended, see JobWait), and Continue when paused.
     */
    static void jobQueue(Context c, Sessions.Session ses, LinearLayout list, MayaChatStyle st) {
        if (ses == null || !ses.parent.isEmpty() || !ses.member.isEmpty()) return;
        java.util.List<JobWait.Item> snap;
        boolean paused;
        synchronized (ses.jobQueue) {
            snap = new java.util.ArrayList<>(ses.jobQueue);
            paused = ses.jobQueuePaused;
        }
        java.util.List<JobWait.Item> vis = JobWait.visible(snap);
        if (vis.isEmpty()) return;
        final ChatHub hub = ChatHub.get(c);
        LinearLayout card;
        if (st != null) {
            card = st.card(c);
        } else {
            card = column(c);
            card.setBackground(rounded(c, CARD, 14));
            card.setPaddingRelative(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        }
        TextView hdr = st != null
                ? st.text(c, c.getString(R.string.maya_queue_title), 12f, 600, st.accentText)
                : text(c, c.getString(R.string.maya_queue_title), 12, ACCENT_TEXT);
        hdr.setPaddingRelative(0, 0, 0, dp(c, 6));
        card.addView(hdr);

        for (final JobWait.Item it : vis) {
            LinearLayout rowBox = column(c);
            rowBox.setPaddingRelative(0, dp(c, 4), 0, dp(c, 4));
            LinearLayout top = row(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String badge = it.state == JobWait.State.RUNNING ? c.getString(R.string.maya_queue_running)
                    : it.state == JobWait.State.NOT_FINISHED ? c.getString(R.string.maya_queue_not_finished)
                    : it.state == JobWait.State.UNCLEAR ? c.getString(it.jobOver ? R.string.maya_queue_unclear_ended
                    : R.string.maya_queue_unclear)
                    : c.getString(R.string.maya_queue_waiting);
            String line = badge + " · " + it.text;
            TextView tv = st != null
                    ? st.text(c, line, 14f, 400, st.text)
                    : text(c, line, 13, TEXT);
            tv.setMaxLines(3);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(tv, weight1());
            if (it.state != JobWait.State.RUNNING && !(it.state == JobWait.State.UNCLEAR && it.jobOver)) {
                ImageButton rm = st != null
                        ? st.iconButton(c, R.drawable.ms_close, c.getString(R.string.maya_queue_remove), st.muted)
                        : iconButton(c, R.drawable.ms_close, c.getString(R.string.maya_queue_remove), MUTED);
                rm.setOnClickListener(v -> hub.jobQueueRemove(ses, it.id));
                int xh = st != null ? dp(c, 44) : dp(c, 36);
                top.addView(rm, new LinearLayout.LayoutParams(xh, xh));
            }
            rowBox.addView(top, full());

            if (it.state == JobWait.State.UNCLEAR && it.jobOver) { // its job ended first: it waits for the owner's tap
                LinearLayout pick = st != null ? new FitRow(c, dp(c, 8)) : row(c);
                pick.setPaddingRelative(0, dp(c, 6), 0, dp(c, 2));
                Button rmb = st != null ? st.outlinedButton(c, c.getString(R.string.maya_queue_remove))
                        : button(c, c.getString(R.string.maya_queue_remove), false);
                rmb.setOnClickListener(v -> {
                    CodexLive.stopSpeech();
                    hub.jobQueueRemove(ses, it.id);
                });
                Button doIt = st != null ? st.mainButton(c, c.getString(R.string.maya_queue_do_it))
                        : button(c, c.getString(R.string.maya_queue_do_it), true);
                doIt.setOnClickListener(v -> {
                    CodexLive.stopSpeech();
                    String err = hub.jobQueueDoIt(ses, it.id);
                    if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
                });
                int bh = st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 40);
                pick.addView(rmb, new LinearLayout.LayoutParams(0, bh, 1));
                LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(0, bh, 1);
                dp2.setMarginStart(dp(c, 8));
                pick.addView(doIt, dp2);
                rowBox.addView(pick, full());
            } else if (it.state == JobWait.State.UNCLEAR) {
                LinearLayout pick = st != null ? new FitRow(c, dp(c, 8)) : row(c);
                pick.setPaddingRelative(0, dp(c, 6), 0, dp(c, 2));
                Button ch = st != null ? st.outlinedButton(c, c.getString(R.string.maya_queue_change_this))
                        : button(c, c.getString(R.string.maya_queue_change_this), false);
                ch.setOnClickListener(v -> {
                    CodexLive.stopSpeech();
                    String msg = hub.jobQueueChooseChange(ses, it.id);
                    if (msg != null) Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
                });
                Button after = st != null ? st.mainButton(c, c.getString(R.string.maya_queue_do_after))
                        : button(c, c.getString(R.string.maya_queue_do_after), true);
                after.setOnClickListener(v -> {
                    CodexLive.stopSpeech();
                    hub.jobQueueChooseAfter(ses, it.id);
                });
                int bh = st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 40);
                pick.addView(ch, new LinearLayout.LayoutParams(0, bh, 1));
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, bh, 1);
                ap.setMarginStart(dp(c, 8));
                pick.addView(after, ap);
                rowBox.addView(pick, full());
            }
            card.addView(rowBox, full());
        }

        if (JobWait.canContinue(snap, paused, ses.running)) {
            Button cont = st != null ? st.mainButton(c, c.getString(R.string.maya_queue_continue))
                    : button(c, c.getString(R.string.maya_queue_continue), true);
            cont.setOnClickListener(v -> {
                CodexLive.stopSpeech();
                String err = hub.jobQueueContinue(ses);
                if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
            cp.topMargin = dp(c, 8);
            card.addView(cont, cp);
        }

        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = dp(c, 8);
        list.addView(card, lp);
    }
}
