package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SafeLog;
import org.telegram.messenger.SafeVault;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** SafeGram: журнал удалённых и изменённых сообщений. */
public class SafeLogActivity extends BaseFragment {

    private static final int MENU_CLEAR = 1;

    private final long dialogId; // 0 = все чаты
    private final String title;
    private LinearLayout list;

    public SafeLogActivity(long dialogId, String title) {
        super();
        this.dialogId = dialogId;
        this.title = title;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(title != null ? title : "🗑 Удалённые и изменённые");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_CLEAR) {
                    confirmClear();
                }
            }
        });
        if (dialogId == 0) {
            ActionBarMenu menu = actionBar.createMenu();
            menu.addItem(MENU_CLEAR, R.drawable.msg_delete);
        }

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        ScrollView scroll = new ScrollView(context);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(10), dp(8), dp(10), dp(24));
        scroll.addView(list, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        fragmentView = root;
        reload();
        return fragmentView;
    }

    private void reload() {
        if (list == null) {
            return;
        }
        final int account = currentAccount;
        Utilities.globalQueue.postRunnable(() -> {
            ArrayList<SafeLog.Entry> entries = SafeLog.load(account, dialogId, 500);
            AndroidUtilities.runOnUIThread(() -> show(entries));
        });
    }

    private void show(ArrayList<SafeLog.Entry> entries) {
        if (list == null || getParentActivity() == null) {
            return;
        }
        list.removeAllViews();
        Context context = getParentActivity();
        if (entries.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("Пока пусто.\n\nКогда кто-то удалит или изменит сообщение, копия появится здесь. Она останется, даже если чат удалят целиком.");
            empty.setGravity(Gravity.CENTER);
            empty.setTextSize(15);
            empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            empty.setPadding(dp(24), dp(60), dp(24), dp(24));
            list.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
        int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
        int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
        for (SafeLog.Entry e : entries) {
            if (!SafeVault.isOpen() && SafeVault.isHidden(e.account, e.dialogId)) {
                continue; // чаты из сейфа видны в журнале только при открытом сейфе
            }
            TextView card = new TextView(context);
            card.setTextSize(15);
            card.setTextColor(textColor);
            card.setPadding(dp(14), dp(10), dp(14), dp(12));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            bg.setCornerRadius(dp(12));
            card.setBackground(bg);

            SpannableStringBuilder sb = new SpannableStringBuilder();
            String head = (e.type == SafeLog.TYPE_DELETED ? "🗑 Удалено" : "✏️ Изменено");
            if (dialogId == 0) {
                head += " · " + safe(e.dialogName);
            }
            int s0 = sb.length();
            sb.append(head);
            sb.setSpan(new StyleSpan(Typeface.BOLD), s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("\n");
            int s1 = sb.length();
            sb.append(safe(e.fromName)).append(" · написано ").append(fmt.format(new Date(e.msgDate * 1000L)))
                    .append(" · ").append(e.type == SafeLog.TYPE_DELETED ? "удалено " : "изменено ").append(fmt.format(new Date(e.eventTime)));
            sb.setSpan(new ForegroundColorSpan(grayColor), s1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("\n\n");
            if (e.type == SafeLog.TYPE_EDITED) {
                int s2 = sb.length();
                sb.append("Было: ");
                sb.setSpan(new StyleSpan(Typeface.BOLD), s2, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(safe(e.oldText)).append("\n");
                int s3 = sb.length();
                sb.append("Стало: ");
                sb.setSpan(new StyleSpan(Typeface.BOLD), s3, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(safe(e.newText));
            } else {
                sb.append(safe(e.oldText));
            }
            card.setText(sb);

            final String copyText = e.type == SafeLog.TYPE_EDITED ? safe(e.oldText) : safe(e.oldText);
            card.setOnClickListener(v -> {
                AndroidUtilities.addToClipboard(copyText);
                Toast.makeText(context, "Скопировано", Toast.LENGTH_SHORT).show();
            });
            final long rowId = e.rowId;
            card.setOnLongClickListener(v -> {
                AlertDialog.Builder b = new AlertDialog.Builder(context);
                b.setTitle("Удалить запись?");
                b.setPositiveButton("Удалить", (d, w) -> {
                    Utilities.globalQueue.postRunnable(() -> {
                        SafeLog.delete(rowId);
                        AndroidUtilities.runOnUIThread(this::reload);
                    });
                });
                b.setNegativeButton("Отмена", null);
                showDialog(b.create());
                return true;
            });
            list.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private void confirmClear() {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(getParentActivity());
        b.setTitle("Очистить журнал?");
        b.setMessage("Все сохранённые удалённые и изменённые сообщения будут стёрты.");
        b.setPositiveButton("Очистить", (d, w) -> {
            final int account = currentAccount;
            Utilities.globalQueue.postRunnable(() -> {
                SafeLog.clear(account);
                AndroidUtilities.runOnUIThread(this::reload);
            });
        });
        b.setNegativeButton("Отмена", null);
        showDialog(b.create());
    }
}
