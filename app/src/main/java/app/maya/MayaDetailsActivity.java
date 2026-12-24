package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Maya's Details screen ({@code Details} from the approved designs; replaces {@code StepsActivity}).
 * Lists every recorded step with ViewHolder recycling for smooth scrolling. Developer notes are
 * shown only when Advanced is enabled and are read off the main thread via {@link MayaChats#readStepOutput}.
 */
public class MayaDetailsActivity extends Activity {
    static final String EXTRA_CHAT_ID = MayaTaskLogic.EXTRA_CHAT_ID;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MayaChats.Listener listener = this::refresh;

    private String chatId = "";
    private MayaLook.Style style;
    private ListView listView;
    private StepAdapter adapter;
    private TextView kickerView;
    private TextView notesHeadingView;
    private TextView notesBodyView;
    private View notesCardView;
    private int selectedIndex = -1;
    private volatile int noteLoadSeq = 0;
    private volatile boolean screenActive = false;
    private boolean built = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatId = MayaTaskLogic.resolveChatId(
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.EXTRA_CHAT_ID),
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.LEGACY_EXTRA_ID));
        MayaLook.secureScreen(this, false, false);
        buildUi();
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        screenActive = true;
        MayaChats.addListener(this, listener);
        refresh();
    }

    @Override
    protected void onStop() {
        screenActive = false;
        noteLoadSeq++;
        MayaChats.removeListener(this, listener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        screenActive = false;
        noteLoadSeq++;
        io.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        style = MayaLook.style(this);
        MayaLook.apply(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(style.p.bg);
        root.setFitsSystemWindows(true);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        int padH = MayaLook.dp(this, 20);
        listView.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 24));
        listView.setClipToPadding(false);

        LinearLayout header = MayaLook.column(this, 8);
        header.setPadding(0, 0, 0, MayaLook.dp(this, 12));
        LinearLayout top = MayaLook.topBar(this, style, getString(R.string.maya_details_title),
                getString(R.string.maya_back), v -> finish());
        header.addView(top);
        kickerView = MayaLook.secondary(this, style, "");
        header.addView(kickerView);
        listView.addHeaderView(header, null, false);

        LinearLayout footer = MayaLook.column(this, 10);
        footer.setPadding(0, MayaLook.dp(this, 16), 0, MayaLook.dp(this, 8));
        notesHeadingView = MayaLook.sectionTitle(this, style, getString(R.string.maya_details_notes_heading));
        footer.addView(notesHeadingView);
        notesCardView = MayaLook.codeCard(this, style, getString(R.string.maya_details_notes_hint));
        notesBodyView = (TextView) ((ViewGroup) notesCardView).getChildAt(0);
        footer.addView(notesCardView);
        listView.addFooterView(footer, null, false);

        adapter = new StepAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            int dataPos = position - listView.getHeaderViewsCount();
            if (dataPos < 0 || dataPos >= adapter.steps.size()) return;
            if (!MayaSettings.advanced(this)) return;
            MayaChats.StepDetail step = adapter.steps.get(dataPos);
            selectedIndex = dataPos;
            loadDeveloperNotes(step);
        });

        root.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        built = true;
    }

    private void refresh() {
        if (!built) return;
        MayaLook.secureScreen(this, false, false);
        MayaLook.Style current = MayaLook.style(this);
        if (current.dark != style.dark || !current.colour.equals(style.colour)
                || current.scale != style.scale) {
            buildUi();
        }
        MayaChats.TaskDetail detail = chatId.isEmpty() ? null : MayaChats.taskDetail(this, chatId);
        boolean known = detail != null && detail.task != null;
        MayaLook.secureScreen(this, known, known && detail.task.isPrivate);
        if (!known) {
            kickerView.setText(getString(R.string.maya_task_missing_body));
            adapter.setSteps(new ArrayList<>(), false);
            notesHeadingView.setVisibility(View.GONE);
            notesCardView.setVisibility(View.GONE);
            return;
        }
        kickerView.setText(detail.task.title);
        boolean advanced = MayaSettings.advanced(this);
        adapter.setSteps(detail.steps, advanced);

        if (advanced) {
            notesHeadingView.setVisibility(View.VISIBLE);
            notesCardView.setVisibility(View.VISIBLE);
            if (selectedIndex < 0 || selectedIndex >= detail.steps.size()) {
                notesBodyView.setText(getString(detail.steps.isEmpty()
                        ? R.string.maya_details_empty : R.string.maya_details_notes_hint));
            }
        } else {
            notesHeadingView.setVisibility(View.GONE);
            notesCardView.setVisibility(View.VISIBLE);
            notesBodyView.setText(getString(R.string.maya_details_notes_off));
        }
    }

    private void loadDeveloperNotes(final MayaChats.StepDetail step) {
        final int seq = ++noteLoadSeq;
        notesBodyView.setText(getString(R.string.maya_details_notes_loading));
        final android.content.Context app = getApplicationContext();
        final boolean hasRef = !step.ref.isEmpty();
        io.execute(() -> {
            MayaTaskLogic.RetryControl control = new MayaTaskLogic.RetryControl() {
                @Override
                public boolean shouldStop() {
                    return !screenActive || seq != noteLoadSeq || isFinishing() || isDestroyed();
                }

                @Override
                public boolean pauseBeforeRetry(long delayMs) {
                    if (shouldStop()) return false;
                    try {
                        Thread.sleep(delayMs);
                        return !shouldStop();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            };
            MayaTaskLogic.StepNotesResult res = MayaTaskLogic.readStepNotesWithRetry(
                    hasRef,
                    step.result,
                    key -> MayaChats.readStepOutput(app, step.ref, key),
                    MayaTaskLogic.STEP_OUTPUT_MAX_ATTEMPTS,
                    MayaTaskLogic.STEP_OUTPUT_RETRY_DELAY_MS,
                    control);
            if (res.status == MayaTaskLogic.StepNotesStatus.CANCELLED) return;
            main.post(() -> {
                if (!screenActive || isFinishing() || isDestroyed() || seq != noteLoadSeq || notesBodyView == null) {
                    return;
                }
                if (res.status == MayaTaskLogic.StepNotesStatus.STILL_LOADING) {
                    // Never show "no output" when readStepOutput returned null ("not ready, ask again").
                    notesBodyView.setText(getString(R.string.maya_details_notes_still_loading));
                    return;
                }
                String text = MayaTaskLogic.developerNotes(step.tool, res.cmd.isEmpty() ? step.title : res.cmd, res.out);
                notesBodyView.setText(text.isEmpty() ? getString(R.string.maya_details_notes_empty) : text);
            });
        });
    }

    private static int iconResForTool(String tool) {
        String t = tool == null ? "" : tool.toLowerCase();
        if (t.contains("photo") || t.contains("screenshot") || t.contains("picture")) return R.drawable.maya_ic_photo;
        if (t.contains("mail")) return R.drawable.maya_ic_mail;
        if (t.contains("call") || t.contains("phone")) return R.drawable.maya_ic_phone;
        if (t.contains("browser") || t.contains("url") || t.contains("web")) return R.drawable.maya_ic_globe;
        if (t.contains("open_app") || t.contains("tap") || t.contains("scroll") || t.contains("type")) return R.drawable.maya_ic_screen;
        if (t.contains("bash") || t.contains("shell")) return R.drawable.maya_ic_term;
        return R.drawable.maya_ic_chat;
    }

    private final class StepAdapter extends BaseAdapter {
        private final List<MayaChats.StepDetail> steps = new ArrayList<>();
        private boolean advanced = false;

        void setSteps(List<MayaChats.StepDetail> next, boolean adv) {
            steps.clear();
            if (next != null) steps.addAll(next);
            advanced = adv;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return steps.isEmpty() ? 1 : steps.size();
        }

        @Override
        public Object getItem(int position) {
            return steps.isEmpty() ? null : steps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean isEnabled(int position) {
            return !steps.isEmpty() && advanced;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (steps.isEmpty()) {
                LinearLayout empty = MayaLook.card(MayaDetailsActivity.this, style,
                        MayaLook.secondary(MayaDetailsActivity.this, style,
                                getString(R.string.maya_details_empty)));
                return empty;
            }
            Holder h;
            if (convertView == null || !(convertView.getTag() instanceof Holder)) {
                LinearLayout card = MayaLook.row(MayaDetailsActivity.this, 14);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setMinimumHeight(MayaLook.dp(MayaDetailsActivity.this, 60));
                int p = MayaLook.dp(MayaDetailsActivity.this, 14);
                card.setPadding(p, p, p, p);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(style.p.card);
                bg.setCornerRadius(MayaLook.dp(MayaDetailsActivity.this, 18));
                bg.setStroke(Math.max(1, MayaLook.dp(MayaDetailsActivity.this, 1)), style.p.line);
                card.setBackground(bg);

                LinearLayout wrap = MayaLook.column(MayaDetailsActivity.this, 0);
                wrap.setPadding(0, 0, 0, MayaLook.dp(MayaDetailsActivity.this, 8));
                wrap.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                h = new Holder();
                h.tile = MayaLook.iconTile(MayaDetailsActivity.this, "screen", 44, style.p.blueBg, style.p.blue);
                h.tileIcon = (ImageView) h.tile.getChildAt(0);
                card.addView(h.tile);

                LinearLayout texts = MayaLook.column(MayaDetailsActivity.this, 2);
                h.title = MayaLook.text(MayaDetailsActivity.this, style, "", 17f, 600, style.p.ink);
                h.sub = MayaLook.secondary(MayaDetailsActivity.this, style, "");
                texts.addView(h.title);
                texts.addView(h.sub);
                card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.status = MayaLook.iconView(MayaDetailsActivity.this, "check", 22, style.p.green);
                h.status.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                card.addView(h.status);

                wrap.setTag(h);
                convertView = wrap;
            } else {
                h = (Holder) convertView.getTag();
            }

            MayaChats.StepDetail step = steps.get(position);
            String title = step.plainText.isEmpty() ? step.title : step.plainText;
            if (step.failed) {
                title = getString(R.string.maya_details_step_failed) + ": " + title;
            }
            h.title.setText(title);

            String sub = PlainWords.line(step.result);
            if (advanced && step.durationMs > 0) {
                String secs = (step.durationMs / 1000.0f) + "s";
                sub = sub.isEmpty() ? secs : sub + " · " + secs;
            }
            h.sub.setText(sub);
            h.sub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);

            h.tileIcon.setImageResource(iconResForTool(step.tool));

            if (step.failed) {
                h.status.setImageResource(R.drawable.maya_ic_x);
                h.status.setImageTintList(android.content.res.ColorStateList.valueOf(style.p.red));
                h.status.setContentDescription(getString(R.string.maya_details_step_failed));
            } else if (step.running) {
                h.status.setImageResource(R.drawable.maya_ic_route);
                h.status.setImageTintList(android.content.res.ColorStateList.valueOf(style.p.gold));
                h.status.setContentDescription(getString(R.string.maya_details_step_running));
            } else {
                h.status.setImageResource(R.drawable.maya_ic_check);
                h.status.setImageTintList(android.content.res.ColorStateList.valueOf(style.p.green));
                h.status.setContentDescription(getString(R.string.maya_details_step_done));
            }
            return convertView;
        }

        private final class Holder {
            FrameLayout tile;
            ImageView tileIcon;
            TextView title;
            TextView sub;
            ImageView status;
        }
    }
}
