package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.SafeVault;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/**
 * Кнопки сейфа поверх списка чатов:
 *   ＋  — добавить чат/канал в сейф
 *   ⚙  — сменить секретный код
 *   ✕  — КРАСНАЯ кнопка: выйти из сейфа в обычный Telegram
 */
public class SafeVaultUi implements SafeVault.Listener {

    private final DialogsActivity fragment;
    private final LinearLayout panel;
    private final TextView badge;

    public SafeVaultUi(DialogsActivity fragment, FrameLayout parent) {
        this.fragment = fragment;
        Context context = parent.getContext();

        // плашка сверху «СЕЙФ»
        badge = new TextView(context);
        badge.setText("🔒 СЕЙФ");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(13);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(12), dp(5), dp(12), dp(5));
        badge.setBackground(round(0xFFD32F2F, dp(14)));
        badge.setVisibility(View.GONE);
        badge.setOnClickListener(v -> toast("Сейф открыт. Красная кнопка — выйти."));

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setVisibility(View.GONE);

        TextView add = circle(context, "＋", 0xFF2E7D32, 44, 24);
        add.setOnClickListener(v -> openPicker());
        panel.addView(add, LayoutHelper.createLinear(44, 44, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 10));

        TextView settings = circle(context, "⚙", 0xFF455A64, 44, 20);
        settings.setOnClickListener(v -> showSettings());
        panel.addView(settings, LayoutHelper.createLinear(44, 44, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 10));

        TextView exit = circle(context, "✕", 0xFFE53935, 56, 26);
        exit.setContentDescription("Выйти из сейфа");
        exit.setOnClickListener(v -> SafeVault.close());
        panel.addView(exit, LayoutHelper.createLinear(56, 56, Gravity.CENTER_HORIZONTAL));

        parent.addView(panel, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.BOTTOM, 20, 0, 0, 14));
        parent.addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, 0, 0, 24));

        SafeVault.addListener(this);
        update();
    }

    private static GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private static TextView circle(Context context, String text, int color, int sizeDp, int textSp) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        tv.setBackground(d);
        tv.setElevation(dp(4));
        return tv;
    }

    /** Двигаем панель вместе с плавающей кнопкой (над нижними вкладками). */
    public void setTranslationY(float y) {
        panel.setTranslationY(y);
        badge.setTranslationY(y);
    }

    @Override
    public void onSafeVaultChanged() {
        update();
    }

    private void update() {
        boolean open = SafeVault.isOpen();
        applySecureFlag(open && SafeVault.isNoScreenshots());
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        badge.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open && !SafeVault.isCodeChanged()) {
            AndroidUtilities.runOnUIThread(() -> {
                if (SafeVault.isOpen() && !SafeVault.isCodeChanged() && fragment.getParentActivity() != null) {
                    toast("Стоит код по умолчанию " + SafeVault.DEFAULT_CODE + " — смени его кнопкой ⚙");
                }
            }, 400);
        }
    }

    /** В сейфе запрещаем скриншоты/запись экрана и прячем превью в «недавних приложениях». */
    private void applySecureFlag(boolean secure) {
        android.app.Activity a = fragment.getParentActivity();
        if (a == null || a.getWindow() == null) {
            return;
        }
        if (secure) {
            a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            // не ломаем собственную настройку Telegram «запрет скриншотов» при код-пароле
            boolean telegramWantsSecure = org.telegram.messenger.SharedConfig.passcodeHash.length() > 0 && !org.telegram.messenger.SharedConfig.allowScreenCapture;
            if (!telegramWantsSecure) {
                a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        }
    }

    // ---------- настройки ----------

    private void showSettings() {
        showSettings(fragment);
    }

    /** Меню SafeGram. Открывается кнопкой ⚙ в сейфе или словом «safegram» в поиске. */
    public static void showSettings(org.telegram.ui.ActionBar.BaseFragment fragment) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        String[] colorNames = {"по умолчанию", "красный", "оранжевый", "фиолетовый", "зелёный", "бирюзовый", "синий", "розовый"};
        int color = SafeVault.getSelfColor();
        CharSequence[] items = new CharSequence[]{
                "🔑 Сменить код сейфа",
                "🎨 Цвет моего ника: " + colorNames[Math.max(0, Math.min(7, color + 1))],
                check(SafeVault.isSelfVerified()) + " Галочка у меня (видно только мне)",
                check(SafeVault.isGhostTyping()) + " Не показывать «печатает…»",
                check(SafeVault.isGhostRead()) + " Не отмечать прочитанным",
                check(SafeVault.isGhostOnline()) + " Невидимка: не показываться «в сети»",
                check(SafeVault.isHideStories()) + " Скрыть истории сверху",
                check(SafeVault.isNoScreenshots()) + " Запрет скриншотов в сейфе",
                "🗑 Журнал удалённых и изменённых",
                check(org.telegram.messenger.SafeLog.isEnabled()) + " Сохранять удалённые и изменённые",
                check(org.telegram.messenger.SafeLog.isBannerEnabled()) + " Баннер сверху, когда удаляют/меняют",
                check(SafeVault.isGhostListen()) + " Не отмечать голосовые и кружки прослушанными",
                check(SafeVault.isGhostStories()) + " Смотреть истории скрытно",
                check(SafeVault.isForwardNoAuthor()) + " Пересылать без «Переслано от»",
                check(org.telegram.messenger.SafeLog.isTrackEnabled()) + " Журнал онлайна и смен профиля",
                check(LauncherIconController.isEnabled(LauncherIconController.LauncherIcon.CALC)) + " Маскировка: иконка «Калькулятор»"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("⚙ SafeGram");
        b.setItems(items, (dialog, which) -> {
            switch (which) {
                case 0:
                    showChangeCode(fragment);
                    return;
                case 1:
                    showColorPicker(fragment);
                    return;
                case 2:
                    SafeVault.setSelfLook(SafeVault.getSelfColor(), !SafeVault.isSelfVerified());
                    break;
                case 3:
                    SafeVault.setGhostTyping(!SafeVault.isGhostTyping());
                    break;
                case 4:
                    SafeVault.setGhostRead(!SafeVault.isGhostRead());
                    break;
                case 5:
                    SafeVault.setGhostOnline(!SafeVault.isGhostOnline());
                    break;
                case 6:
                    SafeVault.setHideStories(!SafeVault.isHideStories());
                    break;
                case 7:
                    SafeVault.setNoScreenshots(!SafeVault.isNoScreenshots());
                    break;
                case 8:
                    fragment.presentFragment(new SafeLogActivity(0, null));
                    return;
                case 9:
                    org.telegram.messenger.SafeLog.setEnabled(!org.telegram.messenger.SafeLog.isEnabled());
                    break;
                case 10:
                    org.telegram.messenger.SafeLog.setBannerEnabled(!org.telegram.messenger.SafeLog.isBannerEnabled());
                    break;
                case 11:
                    SafeVault.setGhostListen(!SafeVault.isGhostListen());
                    break;
                case 12:
                    SafeVault.setGhostStories(!SafeVault.isGhostStories());
                    break;
                case 13:
                    SafeVault.setForwardNoAuthor(!SafeVault.isForwardNoAuthor());
                    break;
                case 14:
                    org.telegram.messenger.SafeLog.setTrackEnabled(!org.telegram.messenger.SafeLog.isTrackEnabled());
                    break;
                case 15: {
                    boolean calc = LauncherIconController.isEnabled(LauncherIconController.LauncherIcon.CALC);
                    LauncherIconController.setIcon(calc ? LauncherIconController.LauncherIcon.DEFAULT : LauncherIconController.LauncherIcon.CALC);
                    toast(context, calc ? "Иконка снова SafeGram. Значок обновится через несколько секунд" : "Теперь это «Калькулятор». Значок на рабочем столе обновится через несколько секунд");
                    return;
                }
            }
            // снова открываем меню, чтобы было видно новое состояние
            AndroidUtilities.runOnUIThread(() -> showSettings(fragment), 150);
        });
        fragment.showDialog(b.create());
    }

    private static String check(boolean on) {
        return on ? "✅" : "⬜";
    }

    private static void showColorPicker(org.telegram.ui.ActionBar.BaseFragment fragment) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        CharSequence[] items = {"⚪ По умолчанию", "🔴 Красный", "🟠 Оранжевый", "🟣 Фиолетовый", "🟢 Зелёный", "🩵 Бирюзовый", "🔵 Синий", "🩷 Розовый"};
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Цвет моего ника");
        b.setItems(items, (dialog, which) -> {
            SafeVault.setSelfLook(which - 1, SafeVault.isSelfVerified());
            AndroidUtilities.runOnUIThread(() -> showSettings(fragment), 150);
        });
        fragment.showDialog(b.create());
    }

    private static void toast(Context context, String text) {
        if (context != null) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show();
        }
    }

    // ---------- свой API ID / Hash (кнопка на экране входа) ----------

    public static void showApiDialog(org.telegram.ui.ActionBar.BaseFragment fragment) {
        android.app.Activity context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor idInput = new EditTextBoldCursor(context);
        idInput.setHint("API ID (только цифры)");
        idInput.setSingleLine(true);
        idInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        idInput.setTextSize(17);
        idInput.setPadding(dp(4), dp(8), dp(4), dp(8));
        if (SafeVault.getCustomApiId() > 0) {
            idInput.setText(String.valueOf(SafeVault.getCustomApiId()));
        }
        box.addView(idInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 6, 24, 0));

        EditTextBoldCursor hashInput = new EditTextBoldCursor(context);
        hashInput.setHint("API Hash (32 символа)");
        hashInput.setSingleLine(true);
        hashInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        hashInput.setTextSize(17);
        hashInput.setPadding(dp(4), dp(8), dp(4), dp(8));
        hashInput.setText(SafeVault.getCustomApiHash());
        box.addView(hashInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 0));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("🔑 Свой API ID / Hash");
        b.setMessage("Возьми их на my.telegram.org → API development tools. Пусто = стандартные. После сохранения приложение перезапустится.\nСейчас: " + (SafeVault.getCustomApiId() > 0 ? "свой (" + SafeVault.getCustomApiId() + ")" : "стандартный"));
        b.setView(box);
        b.setPositiveButton("Сохранить", (dialog, which) -> {
            String idText = idInput.getText() == null ? "" : idInput.getText().toString().trim();
            String hash = hashInput.getText() == null ? "" : hashInput.getText().toString().trim().toLowerCase();
            int id;
            try {
                id = Integer.parseInt(idText);
            } catch (Exception e) {
                id = 0;
            }
            if (id <= 0 || !hash.matches("[0-9a-f]{32}")) {
                toast(context, "Неверно: API ID — число, API Hash — 32 символа (0-9, a-f)");
                return;
            }
            SafeVault.setCustomApi(id, hash);
            toast(context, "Сохранено, перезапуск…");
            AndroidUtilities.runOnUIThread(() -> SafeVault.restartApp(context), 600);
        });
        b.setNeutralButton("Сбросить", (dialog, which) -> {
            SafeVault.setCustomApi(0, "");
            toast(context, "Стандартные значения, перезапуск…");
            AndroidUtilities.runOnUIThread(() -> SafeVault.restartApp(context), 600);
        });
        b.setNegativeButton("Отмена", null);
        fragment.showDialog(b.create());
    }

    public void destroy() {
        applySecureFlag(false);
        SafeVault.removeListener(this);
        ViewGroup p = (ViewGroup) panel.getParent();
        if (p != null) {
            p.removeView(panel);
            p.removeView(badge);
        }
    }

    private void toast(String text) {
        if (fragment.getParentActivity() != null) {
            Toast.makeText(fragment.getParentActivity(), text, Toast.LENGTH_LONG).show();
        }
    }

    // ---------- добавить чат в сейф ----------

    private void openPicker() {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putBoolean("checkCanWrite", false);
        args.putBoolean("safeVaultPicker", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_DEFAULT);
        args.putBoolean("allowGlobalSearch", false);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((f, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            ArrayList<Long> ids = new ArrayList<>();
            for (MessagesStorage.TopicKey key : dids) {
                ids.add(key.dialogId);
            }
            SafeVault.hide(fragment.getCurrentAccount(), ids);
            f.finishFragment();
            toast("Добавлено в сейф");
            return true;
        });
        fragment.presentFragment(picker);
    }

    // ---------- смена кода ----------

    private static void showChangeCode(org.telegram.ui.ActionBar.BaseFragment fragment) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setHint("Новый код (от 4 символов)");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setTextSize(18);
        input.setPadding(dp(4), dp(8), dp(4), dp(8));
        FrameLayout wrap = new FrameLayout(context);
        wrap.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 24, 6, 24, 0));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Код сейфа");
        b.setMessage("Введи этот код в строку поиска — откроется сейф. Код хранится только в виде хэша.");
        b.setView(wrap);
        b.setPositiveButton("Сохранить", (dialog, which) -> {
            String code = input.getText() == null ? "" : input.getText().toString().trim();
            if (code.length() < 4) {
                toast(context, "Код слишком короткий — минимум 4 символа");
                return;
            }
            SafeVault.setCode(code);
            toast(context, "Код сохранён. Не забудь его!");
        });
        b.setNegativeButton("Отмена", null);
        fragment.showDialog(b.create());
    }

    // ---------- локальная правка сообщения ----------

    public static void showLocalEditDialog(ChatActivity chat, org.telegram.messenger.MessageObject obj) {
        Context context = chat.getParentActivity();
        if (context == null || obj == null || obj.messageOwner == null) {
            return;
        }
        final int account = chat.getCurrentAccount();
        final org.telegram.tgnet.TLRPC.Message msg = obj.messageOwner;
        final boolean edited = SafeVault.hasLocalEdit(account, msg);
        String current = msg.message == null ? "" : msg.message;
        if (edited && current.endsWith(SafeVault.LOCAL_EDIT_MARK)) {
            current = current.substring(0, current.length() - SafeVault.LOCAL_EDIT_MARK.length());
        }

        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setText(current);
        input.setTextSize(17);
        input.setMaxLines(8);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setPadding(dp(4), dp(8), dp(4), dp(8));
        FrameLayout wrap = new FrameLayout(context);
        wrap.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 24, 6, 24, 0));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("✎ Изменить локально");
        b.setMessage("Текст поменяется только у тебя на телефоне. У собеседника и на серверах ничего не меняется. Изменённое сообщение помечается значком ✎.");
        b.setView(wrap);
        b.setPositiveButton("Сохранить", (dialog, which) -> {
            String text = input.getText() == null ? "" : input.getText().toString();
            if (text.trim().isEmpty()) {
                toast(context, "Текст пустой");
                return;
            }
            SafeVault.setLocalEdit(account, msg, text);
            refreshMessage(account, obj);
        });
        if (edited) {
            b.setNeutralButton("Вернуть оригинал", (dialog, which) -> {
                SafeVault.removeLocalEdit(account, msg);
                refreshMessage(account, obj);
            });
        }
        b.setNegativeButton("Отмена", null);
        chat.showDialog(b.create());
    }

    private static void refreshMessage(int account, org.telegram.messenger.MessageObject old) {
        try {
            org.telegram.messenger.MessageObject fresh = new org.telegram.messenger.MessageObject(account, old.messageOwner, old.replyMessageObject, true, true);
            ArrayList<org.telegram.messenger.MessageObject> list = new ArrayList<>();
            list.add(fresh);
            org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(
                    org.telegram.messenger.NotificationCenter.replaceMessagesObjects, old.getDialogId(), list);
        } catch (Exception e) {
            org.telegram.messenger.FileLog.e(e);
        }
    }

    // ---------- окно «Инфо SafeGram» о человеке ----------

    public static void showUserInfo(org.telegram.ui.ActionBar.BaseFragment fragment, long userOrChatId, long chatDialogId) {
        android.app.Activity context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        org.telegram.messenger.MessagesController mc = org.telegram.messenger.MessagesController.getInstance(account);
        String name;
        String username = null;
        if (userOrChatId > 0) {
            org.telegram.tgnet.TLRPC.User u = mc.getUser(userOrChatId);
            name = u != null ? org.telegram.messenger.UserObject.getUserName(u) : String.valueOf(userOrChatId);
            username = u != null ? org.telegram.messenger.UserObject.getPublicUsername(u) : null;
        } else {
            org.telegram.tgnet.TLRPC.Chat c = mc.getChat(-userOrChatId);
            name = c != null ? c.title : String.valueOf(userOrChatId);
            username = c != null ? org.telegram.messenger.ChatObject.getPublicUsername(c) : null;
        }
        final String finalName = name;
        final String finalUsername = username;
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("👤 ").append(finalName).append("\n");
            if (finalUsername != null && !finalUsername.isEmpty()) {
                sb.append("@").append(finalUsername).append("\n");
            }
            sb.append("🆔 ID: ").append(userOrChatId > 0 ? userOrChatId : -userOrChatId).append("\n");
            if (userOrChatId > 0) {
                sb.append("📅 Аккаунт создан: ").append(org.telegram.messenger.SafeLog.estimateRegDate(userOrChatId)).append(" (примерно, по ID)\n");
            }
            if (chatDialogId != 0 && chatDialogId != userOrChatId) {
                sb.append("💬 ID этого чата: ").append(chatDialogId).append("\n");
            }
            sb.append("\n");
            if (userOrChatId > 0) {
                sb.append(org.telegram.messenger.SafeLog.buildReport(account, userOrChatId));
            }
            final String text = sb.toString();
            AndroidUtilities.runOnUIThread(() -> {
                if (fragment.getParentActivity() == null) {
                    return;
                }
                AlertDialog.Builder b = new AlertDialog.Builder(fragment.getParentActivity());
                b.setTitle("ℹ️ Инфо SafeGram");
                b.setMessage(text);
                b.setPositiveButton("Копировать ID", (d, w) -> {
                    AndroidUtilities.addToClipboard(String.valueOf(userOrChatId > 0 ? userOrChatId : -userOrChatId));
                    toast(fragment.getParentActivity(), "ID скопирован");
                });
                if (chatDialogId != 0 && chatDialogId != userOrChatId) {
                    b.setNeutralButton("ID чата", (d, w) -> {
                        AndroidUtilities.addToClipboard(String.valueOf(chatDialogId));
                        toast(fragment.getParentActivity(), "ID чата скопирован");
                    });
                }
                b.setNegativeButton("Закрыть", null);
                fragment.showDialog(b.create());
            });
        });
    }
}
