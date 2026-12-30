package app.questparty.extension.ui;

import static app.questparty.extension.ui.Texts.get;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.questparty.extension.QuestParty;
import app.questparty.extension.teleparty.ChatMessage;
import app.questparty.extension.teleparty.Party;
import app.questparty.extension.teleparty.PartyLink;

/**
 * The party button and panel of one screen. Everything is a plain view inside the window of the activity,
 * because separate windows are not reliable inside an immersive environment.
 */
public final class PartyOverlay {
    private static final int SURFACE = 0xFF14161D;
    private static final int FIELD = 0xFF262A35;
    private static final int TEXT = 0xFFF5F6F8;
    private static final int TEXT_SECONDARY = 0xFFB4BAC6;
    private static final int ACCENT = 0xFF2F7BF6;
    private static final int ACTIVE = 0xFF58D68D;
    private static final long NOTICE_MS = 6_000;

    private final Activity activity;
    private final QuestParty app;
    private final Party party;
    private final boolean isPlayback;
    private final float density;

    private final FrameLayout root;
    private final ImageView button;
    private final TextView notice;
    private final Runnable hideNotice;

    private LinearLayout panel;
    private Party.Status shownStatus;
    private TextView statusLine;
    private LinearLayout messages;
    private ScrollView messageScroll;
    private EditText nicknameField;

    public PartyOverlay(Activity activity, QuestParty app, boolean isPlayback) {
        this.activity = activity;
        this.app = app;
        this.party = app.party();
        this.isPlayback = isPlayback;
        density = activity.getResources().getDisplayMetrics().density;
        root = activity.findViewById(android.R.id.content);

        button = new ImageView(activity);
        button.setContentDescription("Teleparty");
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        onClick(button, () -> togglePanel());
        addButton();

        notice = text("", 16, TEXT);
        notice.setBackground(shape(SURFACE, 14));
        notice.setPadding(dp(18), dp(12), dp(18), dp(12));
        notice.setMaxWidth(dp(460));
        notice.setMaxLines(4);
        notice.setEllipsize(TextUtils.TruncateAt.END);
        notice.setVisibility(View.GONE);
        FrameLayout.LayoutParams noticeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        noticeParams.setMargins(dp(32), 0, dp(32), dp(120));
        root.addView(notice, noticeParams);
        hideNotice = () -> notice.setVisibility(View.GONE);

        refresh();
    }

    /** In the player the button belongs to the controls, so that it hides together with them. */
    private void addButton() {
        if (isPlayback) {
            int id = activity.getResources().getIdentifier("topIconsGroup", "id", activity.getPackageName());
            View icons = id == 0 ? null : activity.findViewById(id);
            if (icons instanceof LinearLayout) {
                button.setBackground(ripple(Color.TRANSPARENT, 24));
                ((LinearLayout) icons).addView(button, 0, new LinearLayout.LayoutParams(dp(48), dp(48)));
                return;
            }
        }
        button.setBackground(ripple(SURFACE, 28));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(56), dp(56),
                isPlayback ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.BOTTOM | Gravity.END);
        params.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(button, params);
    }

    public void detach() {
        notice.removeCallbacks(hideNotice);
        root.removeView(notice);
        if (panel != null) root.removeView(panel);
        if (button.getParent() instanceof ViewGroup) ((ViewGroup) button.getParent()).removeView(button);
    }

    /** Shows the current state of the party. */
    public void refresh() {
        boolean inParty = party.status() != Party.Status.IDLE;
        button.setImageDrawable(new PartyIcon(inParty ? ACTIVE : TEXT));
        if (panel == null) return;

        boolean sameLayout = isActive(party.status()) && isActive(shownStatus);
        if (!sameLayout) {
            buildPanel();
        } else {
            updateStatusLine();
            if (shownStatus == Party.Status.RECONNECTING && party.status() == Party.Status.ACTIVE) {
                messages.removeAllViews();
                for (ChatMessage message : party.chat()) addMessage(message);
            }
        }
        shownStatus = party.status();
    }

    public void showMessage(ChatMessage message) {
        if (panel != null && messages != null) {
            addMessage(message);
        } else if (!message.isOwn) {
            showNotice(line(message));
        }
    }

    public void showNotice(String message) {
        notice.setText(message);
        notice.setVisibility(View.VISIBLE);
        notice.bringToFront();
        notice.removeCallbacks(hideNotice);
        notice.postDelayed(hideNotice, NOTICE_MS);
    }

    private static boolean isActive(Party.Status status) {
        return status == Party.Status.ACTIVE || status == Party.Status.RECONNECTING;
    }

    private void togglePanel() {
        if (panel != null) {
            closePanel();
            return;
        }
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(shape(SURFACE, 20));
        panel.setPadding(dp(24), dp(20), dp(24), dp(24));
        panel.setClickable(true); // Do not pass clicks to the player behind the panel.
        panel.setElevation(dp(8));
        buildPanel();
        shownStatus = party.status();
        int width = Math.min(dp(380), Math.max(dp(280), root.getWidth() - dp(48)));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        params.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(panel, params);
    }

    private void closePanel() {
        saveNickname();
        hideKeyboard();
        root.removeView(panel);
        panel = null;
        messages = null;
        messageScroll = null;
        statusLine = null;
        nicknameField = null;
    }

    private void buildPanel() {
        saveNickname();
        panel.removeAllViews();
        messages = null;
        messageScroll = null;
        statusLine = null;
        nicknameField = null;

        LinearLayout header = row();
        TextView title = text("Teleparty", 20, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, weighted());
        TextView close = textButton(get("閉じる", "Close"));
        onClick(close, () -> closePanel());
        header.addView(close);
        panel.addView(header);

        switch (party.status()) {
            case IDLE:
                buildStart();
                break;
            case CONNECTING:
                panel.addView(text(get("接続しています…", "Connecting…"), 16, TEXT_SECONDARY), spaced(16));
                TextView cancel = secondaryButton(get("キャンセル", "Cancel"));
                onClick(cancel, () -> party.leave());
                panel.addView(cancel, spaced(20));
                break;
            default:
                buildParty();
                break;
        }
    }

    private void buildStart() {
        panel.addView(text(get("表示名（任意）", "Display name (optional)"), 14, TEXT_SECONDARY), spaced(12));
        nicknameField = field("");
        nicknameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(19)});
        nicknameField.setText(app.nickname());
        panel.addView(nicknameField, spaced(6));

        if (isPlayback) {
            TextView host = primaryButton(get("この作品でパーティーを始める", "Start a party for this video"));
            onClick(host, () -> {
                saveNickname();
                hideKeyboard();
                party.host();
            });
            panel.addView(host, spaced(20));
        } else {
            panel.addView(text(get("パーティーを始めるには、作品を再生してからプレーヤー上部の同じアイコンを押します。",
                    "To start a party, play a video and use the same icon at the top of the player."),
                    14, TEXT_SECONDARY), spaced(16));
        }

        panel.addView(text(get("招待リンク", "Invite link"), 14, TEXT_SECONDARY), spaced(24));
        EditText link = field("https://www.teleparty.com/join/…");
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String copied = clipboardLink();
        if (copied != null) link.setText(copied);
        panel.addView(link, spaced(6));

        TextView join = secondaryButton(get("リンクのパーティーに参加", "Join the party"));
        Runnable submit = () -> {
            String typed = link.getText().toString();
            // The link may have been copied after the panel was opened.
            if (typed.trim().isEmpty() && clipboardLink() != null) {
                typed = clipboardLink();
                link.setText(typed);
            }
            String sessionId = PartyLink.parse(typed);
            if (sessionId == null) {
                showNotice(get("Teleparty の招待リンクを貼り付けてください。", "Paste a Teleparty invite link."));
                return;
            }
            saveNickname();
            hideKeyboard();
            party.join(sessionId);
        };
        onClick(join, () -> submit.run());
        onSubmit(link, EditorInfo.IME_ACTION_GO, submit);
        panel.addView(join, spaced(12));
    }

    private void buildParty() {
        statusLine = text("", 14, TEXT_SECONDARY);
        panel.addView(statusLine, spaced(4));
        updateStatusLine();

        TextView copy = primaryButton(get("招待リンクをコピー", "Copy invite link"));
        onClick(copy, () -> {
            String link = party.link();
            if (link == null) return;
            clipboard().setPrimaryClip(ClipData.newPlainText("Teleparty", link));
            showNotice(get("コピーしました: ", "Copied: ") + link);
        });
        panel.addView(copy, spaced(16));

        if (!isPlayback) {
            TextView open = secondaryButton(get("パーティーの作品を開く", "Open the party's video"));
            onClick(open, () -> {
                closePanel();
                party.openVideo();
            });
            panel.addView(open, spaced(10));
        }

        messageScroll = new ScrollView(activity);
        messageScroll.setBackground(shape(FIELD, 12));
        messageScroll.setPadding(dp(14), dp(10), dp(14), dp(10));
        messages = new LinearLayout(activity);
        messages.setOrientation(LinearLayout.VERTICAL);
        messageScroll.addView(messages);
        LinearLayout.LayoutParams scrollParams = spaced(16);
        scrollParams.height = dp(220);
        scrollParams.weight = 1; // Only the chat becomes smaller in a low window.
        panel.addView(messageScroll, scrollParams);
        for (ChatMessage message : party.chat()) addMessage(message);

        LinearLayout chatRow = row();
        EditText input = field(get("メッセージ", "Message"));
        chatRow.addView(input, weighted());
        TextView send = textButton(get("送信", "Send"));
        Runnable submit = () -> {
            // Without a connection the text stays, and the status line says so.
            if (party.sendChat(input.getText().toString())) input.setText("");
        };
        onClick(send, () -> submit.run());
        onSubmit(input, EditorInfo.IME_ACTION_SEND, submit);
        chatRow.addView(send);
        panel.addView(chatRow, spaced(10));

        TextView leave = secondaryButton(get("パーティーから抜ける", "Leave the party"));
        onClick(leave, () -> party.leave());
        panel.addView(leave, spaced(12));
    }

    private void updateStatusLine() {
        if (statusLine == null) return;
        int count = party.memberCount();
        statusLine.setText(party.status() == Party.Status.RECONNECTING
                ? get("再接続しています…", "Reconnecting…")
                : get(count + "人が参加中", count + (count == 1 ? " person here" : " people here")));
    }

    private void addMessage(ChatMessage message) {
        TextView view = text(line(message), 15, message.isSystem ? TEXT_SECONDARY : TEXT);
        messages.addView(view, spaced(messages.getChildCount() == 0 ? 0 : 6));
        messageScroll.post(() -> {
            if (messageScroll != null) messageScroll.scrollTo(0, messages.getHeight());
        });
    }

    /** The text of a system message, such as "paused the video", does not say who did it. */
    private static String line(ChatMessage message) {
        return name(message) + (message.isSystem ? " " : ": ") + message.body;
    }

    private static String name(ChatMessage message) {
        if (message.isOwn) return get("自分", "You");
        return message.nickname.isEmpty() ? get("ゲスト", "Guest") : message.nickname;
    }

    private void saveNickname() {
        if (nicknameField != null) app.saveNickname(nicknameField.getText().toString());
    }

    private ClipboardManager clipboard() {
        return (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
    }

    /** @return The text of the clipboard if it contains an invite link, otherwise null. */
    private String clipboardLink() {
        ClipData clip = clipboard().getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        CharSequence copied = clip.getItemAt(0).coerceToText(activity);
        if (copied == null || !copied.toString().contains("teleparty.com/")) return null;
        String sessionId = PartyLink.parse(copied.toString());
        return sessionId == null ? null : PartyLink.build(sessionId);
    }

    private void hideKeyboard() {
        InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    /** An unexpected change in the app must not turn a button press into a crash. */
    private static void guard(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | LinkageError e) {
            Log.e(QuestParty.TAG, "Action failed", e);
        }
    }

    private static void onClick(View view, Runnable action) {
        view.setOnClickListener(v -> guard(action));
    }

    // Small view helpers.

    private int dp(int value) {
        return Math.round(value * density);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape(color, radius), shape(Color.WHITE, radius));
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        return params;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private TextView button(String label, int color) {
        TextView view = text(label, 16, TEXT);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        view.setPadding(dp(16), dp(10), dp(16), dp(10));
        view.setBackground(ripple(color, 12));
        view.setFocusable(true);
        return view;
    }

    private TextView primaryButton(String label) {
        return button(label, ACCENT);
    }

    private TextView secondaryButton(String label) {
        return button(label, FIELD);
    }

    private TextView textButton(String label) {
        return button(label, Color.TRANSPARENT);
    }

    private EditText field(String hint) {
        EditText field = new EditText(activity);
        field.setHint(hint);
        field.setTextSize(16);
        field.setTextColor(TEXT);
        field.setHintTextColor(0xFF8A91A0);
        field.setBackground(shape(FIELD, 12));
        field.setMinHeight(dp(48));
        field.setPadding(dp(14), dp(10), dp(14), dp(10));
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setSingleLine(true);
        return field;
    }

    private static void onSubmit(EditText field, int action, Runnable submit) {
        field.setImeOptions(action);
        field.setOnEditorActionListener((view, actionId, event) -> {
            boolean enter = event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (actionId != action && !enter) return false;
            guard(submit);
            return true;
        });
    }
}
