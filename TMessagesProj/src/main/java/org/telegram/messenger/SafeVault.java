package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.tgnet.TLRPC;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * «Сейф» — скрытые чаты.
 *
 * Чаты из сейфа:
 *  - не видны в общем списке, во вкладках-папках, в архиве, в поиске и в ярлыках;
 *  - не присылают уведомлений и не увеличивают счётчик на иконке;
 *  - всё хранится только на этом телефоне, на сервер Telegram ничего не уходит,
 *    поэтому собеседник ничего не замечает.
 *
 * Открывается вводом секретного кода в строку поиска, закрывается красной кнопкой.
 */
public class SafeVault {

    public interface Listener {
        void onSafeVaultChanged();
    }

    public static final String DEFAULT_CODE = "*1337#";

    private static final String PREFS = "safe_vault";
    private static final Object lock = new Object();
    private static final HashMap<Integer, HashSet<Long>> hiddenByAccount = new HashMap<>();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final HashMap<Long, TLRPC.Dialog> stubDialogs = new HashMap<>();

    private static volatile boolean open;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------- состояние ----------

    public static boolean isOpen() {
        return open;
    }

    public static void open() {
        if (!open) {
            open = true;
            notifyChanged();
        }
    }

    public static void close() {
        if (open) {
            open = false;
            notifyChanged();
        }
    }

    // ---------- список скрытых ----------

    private static HashSet<Long> set(int account) {
        HashSet<Long> s = hiddenByAccount.get(account);
        if (s == null) {
            s = new HashSet<>();
            Set<String> raw = prefs().getStringSet("ids_" + account, null);
            if (raw != null) {
                for (String v : raw) {
                    try {
                        s.add(Long.parseLong(v));
                    } catch (Exception ignore) {
                    }
                }
            }
            hiddenByAccount.put(account, s);
        }
        return s;
    }

    private static void save(int account, HashSet<Long> s) {
        HashSet<String> raw = new HashSet<>();
        for (Long id : s) {
            raw.add(String.valueOf(id));
        }
        prefs().edit().putStringSet("ids_" + account, raw).apply();
    }

    public static boolean isHidden(int account, long dialogId) {
        if (dialogId == 0) {
            return false;
        }
        synchronized (lock) {
            HashSet<Long> s = set(account);
            return !s.isEmpty() && s.contains(dialogId);
        }
    }

    public static boolean hasHidden(int account) {
        synchronized (lock) {
            return !set(account).isEmpty();
        }
    }

    public static ArrayList<Long> getHidden(int account) {
        synchronized (lock) {
            return new ArrayList<>(set(account));
        }
    }

    public static void hide(int account, ArrayList<Long> dialogIds) {
        synchronized (lock) {
            HashSet<Long> s = set(account);
            for (Long id : dialogIds) {
                if (id != null && id != 0) {
                    s.add(id);
                }
            }
            save(account, s);
        }
        // убираем уже показанные уведомления от этих чатов
        for (Long id : dialogIds) {
            if (id != null) {
                try {
                    NotificationsController.getInstance(account).removeNotificationsForDialog(id);
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
        }
        afterListChanged(account);
    }

    public static void unhide(int account, ArrayList<Long> dialogIds) {
        synchronized (lock) {
            HashSet<Long> s = set(account);
            for (Long id : dialogIds) {
                s.remove(id);
                stubDialogs.remove(id);
            }
            save(account, s);
        }
        afterListChanged(account);
    }

    private static void afterListChanged(int account) {
        try {
            MediaDataController.getInstance(account).buildShortcuts();
        } catch (Exception e) {
            FileLog.e(e);
        }
        try {
            MessagesStorage.getInstance(account).safeVaultRecount();
        } catch (Exception e) {
            FileLog.e(e);
        }
        try {
            NotificationsController.getInstance(account).updateBadge();
        } catch (Exception e) {
            FileLog.e(e);
        }
        notifyChanged();
    }

    // ---------- доп. функции ----------

    public static boolean isGhostTyping() {
        return prefs().getBoolean("ghost_typing", false);
    }

    public static void setGhostTyping(boolean value) {
        prefs().edit().putBoolean("ghost_typing", value).apply();
    }

    public static boolean isNoScreenshots() {
        return prefs().getBoolean("no_screenshots", false);
    }

    public static void setNoScreenshots(boolean value) {
        prefs().edit().putBoolean("no_screenshots", value).apply();
        notifyChanged();
    }

    public static boolean isGhostListen() {
        return prefs().getBoolean("ghost_listen", false);
    }

    public static void setGhostListen(boolean value) {
        prefs().edit().putBoolean("ghost_listen", value).apply();
    }

    public static boolean isGhostStories() {
        return prefs().getBoolean("ghost_stories", false);
    }

    public static void setGhostStories(boolean value) {
        prefs().edit().putBoolean("ghost_stories", value).apply();
    }

    public static boolean isForwardNoAuthor() {
        return prefs().getBoolean("forward_no_author", false);
    }

    public static void setForwardNoAuthor(boolean value) {
        prefs().edit().putBoolean("forward_no_author", value).apply();
    }

    public static boolean isGhostRead() {
        return prefs().getBoolean("ghost_read", false);
    }

    public static void setGhostRead(boolean value) {
        prefs().edit().putBoolean("ghost_read", value).apply();
    }

    public static boolean isGhostOnline() {
        return prefs().getBoolean("ghost_online", false);
    }

    public static void setGhostOnline(boolean value) {
        prefs().edit().putBoolean("ghost_online", value).apply();
    }

    public static boolean isHideStories() {
        return prefs().getBoolean("hide_stories", false);
    }

    public static void setHideStories(boolean value) {
        prefs().edit().putBoolean("hide_stories", value).apply();
        notifyChanged();
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.storiesUpdated);
                }
            }
        });
    }

    // ---------- свой ник: цвет и галочка (только у тебя на телефоне) ----------

    /** -1 = цвет по умолчанию, 0..6 = цвета Telegram. */
    public static int getSelfColor() {
        return prefs().getInt("self_color", -1);
    }

    public static boolean isSelfVerified() {
        return prefs().getBoolean("self_verified", false);
    }

    private static boolean isSelf(int account, TLRPC.User user) {
        if (user == null || user.id == 0) {
            return false;
        }
        long self = UserConfig.getInstance(account).clientUserId;
        return self != 0 && self == user.id;
    }

    /** Вызывается при каждом обновлении пользователя: накладывает твой цвет/галочку на твой профиль. */
    public static void decorateSelf(int account, TLRPC.User user) {
        if (!isSelf(account, user)) {
            return;
        }
        if (isSelfVerified()) {
            user.verified = true;
        }
        int color = getSelfColor();
        if (color >= 0) {
            TLRPC.TL_peerColor pc = new TLRPC.TL_peerColor();
            pc.flags = 1;
            pc.color = color;
            user.color = pc;
        }
    }

    public static void setSelfLook(int color, boolean verified) {
        boolean wasVerified = isSelfVerified();
        int wasColor = getSelfColor();
        prefs().edit().putInt("self_color", color).putBoolean("self_verified", verified).apply();
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                UserConfig uc = UserConfig.getInstance(a);
                if (!uc.isClientActivated()) {
                    continue;
                }
                MessagesController mc = MessagesController.getInstance(a);
                TLRPC.User[] list = new TLRPC.User[]{mc.getUser(uc.clientUserId), uc.getCurrentUser()};
                for (TLRPC.User u : list) {
                    if (u == null) {
                        continue;
                    }
                    if (wasVerified && !verified) {
                        u.verified = false;
                    }
                    if (wasColor >= 0 && color < 0) {
                        u.color = null;
                    }
                    decorateSelf(a, u);
                }
                TLRPC.User me = mc.getUser(uc.clientUserId);
                if ((wasVerified && !verified) || (wasColor >= 0 && color < 0)) {
                    // подтягиваем настоящие данные с сервера
                    if (me != null) {
                        try {
                            mc.loadFullUser(me, 0, true);
                        } catch (Exception e) {
                            FileLog.e(e);
                        }
                    }
                }
                NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_ALL);
                NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.mainUserInfoChanged);
            }
        });
    }

    // ---------- свой API ID / API Hash (с my.telegram.org) ----------

    public static int getCustomApiId() {
        return prefs().getInt("api_id", 0);
    }

    public static String getCustomApiHash() {
        return prefs().getString("api_hash", "");
    }

    /** Вызывается при старте приложения, до подключения к серверам. */
    public static void applyCustomApi() {
        try {
            int id = getCustomApiId();
            String hash = getCustomApiHash();
            if (id > 0 && hash != null && hash.length() == 32) {
                BuildVars.APP_ID = id;
                BuildVars.APP_HASH = hash;
                // эти функции работают только с официальным app id
                BuildVars.SUPPORTS_PASSKEYS = false;
                BuildVars.SUPPORTS_FPNV = false;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static void setCustomApi(int id, String hash) {
        if (id <= 0) {
            prefs().edit().remove("api_id").remove("api_hash").commit();
        } else {
            prefs().edit().putInt("api_id", id).putString("api_hash", hash.trim().toLowerCase()).commit();
        }
    }

    /** Перезапуск приложения (нужен после смены API ID). */
    public static void restartApp(android.app.Activity activity) {
        try {
            Context ctx = activity.getApplicationContext();
            android.content.Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(ctx, 777, intent,
                        android.app.PendingIntent.FLAG_CANCEL_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
                android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 400, pi);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        activity.finishAffinity();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    // ---------- локальная правка чужих сообщений ----------
    // Меняется только то, что видишь ТЫ. На серверах и у собеседника всё остаётся как было.
    // Изменённое сообщение помечается значком ✎, чтобы скриншот нельзя было выдать за настоящую переписку.

    public static final String LOCAL_EDIT_MARK = "  ✎";
    private static volatile Boolean anyEdits;

    private static SharedPreferences editPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("safegram_edits", Context.MODE_PRIVATE);
    }

    private static String editKey(int account, TLRPC.Message m) {
        return account + "_" + MessageObject.getDialogId(m) + "_" + m.id;
    }

    public static boolean hasLocalEdit(int account, TLRPC.Message m) {
        if (m == null || m.id <= 0 || ApplicationLoader.applicationContext == null) {
            return false;
        }
        return editPrefs().contains("t_" + editKey(account, m));
    }

    public static void applyLocalEdit(int account, TLRPC.Message m) {
        if (m == null || m.id <= 0 || ApplicationLoader.applicationContext == null) {
            return;
        }
        if (anyEdits == null) {
            anyEdits = !editPrefs().getAll().isEmpty();
        }
        if (!anyEdits) {
            return;
        }
        SharedPreferences p = editPrefs();
        String text = p.getString("t_" + editKey(account, m), null);
        if (text != null) {
            m.message = text + LOCAL_EDIT_MARK;
            m.entities = new ArrayList<>();
        }
    }

    /** Сохраняет новый текст. original — настоящий текст до правки (нужен, чтобы вернуть). */
    public static void setLocalEdit(int account, TLRPC.Message m, String text) {
        String key = editKey(account, m);
        SharedPreferences p = editPrefs();
        SharedPreferences.Editor e = p.edit();
        if (!p.contains("o_" + key)) {
            e.putString("o_" + key, m.message == null ? "" : m.message);
        }
        e.putString("t_" + key, text).apply();
        anyEdits = true;
        m.message = text + LOCAL_EDIT_MARK;
        m.entities = new ArrayList<>();
    }

    public static void removeLocalEdit(int account, TLRPC.Message m) {
        String key = editKey(account, m);
        SharedPreferences p = editPrefs();
        String original = p.getString("o_" + key, null);
        p.edit().remove("t_" + key).remove("o_" + key).commit();
        anyEdits = !p.getAll().isEmpty();
        if (original != null) {
            m.message = original;
        }
    }

    public static String getOriginalText(int account, TLRPC.Message m) {
        String original = editPrefs().getString("o_" + editKey(account, m), null);
        return original != null ? original : (m.message == null ? "" : m.message);
    }

    // ---------- код ----------

    private static String hash(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(("tg_safe_vault:" + text).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return text;
        }
    }

    public static boolean isCodeChanged() {
        return prefs().contains("code_hash");
    }

    public static boolean checkCode(String text) {
        if (text == null) {
            return false;
        }
        text = text.trim();
        if (text.length() < 3) {
            return false;
        }
        String stored = prefs().getString("code_hash", null);
        if (stored == null) {
            return DEFAULT_CODE.equals(text);
        }
        return stored.equals(hash(text));
    }

    public static void setCode(String code) {
        prefs().edit().putString("code_hash", hash(code.trim())).apply();
    }

    // ---------- фильтрация списков ----------

    /** Убирает скрытые чаты из списка (когда сейф закрыт). Возвращает тот же список, если скрывать нечего. */
    public static ArrayList<TLRPC.Dialog> withoutHidden(int account, ArrayList<TLRPC.Dialog> src) {
        if (src == null) {
            return null;
        }
        synchronized (lock) {
            HashSet<Long> s = set(account);
            if (s.isEmpty()) {
                return src;
            }
            boolean any = false;
            for (int i = 0, n = src.size(); i < n; i++) {
                TLRPC.Dialog d = src.get(i);
                if (d != null && s.contains(d.id)) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                return src;
            }
            ArrayList<TLRPC.Dialog> out = new ArrayList<>(src.size());
            for (int i = 0, n = src.size(); i < n; i++) {
                TLRPC.Dialog d = src.get(i);
                if (d == null || !s.contains(d.id)) {
                    out.add(d);
                }
            }
            return out;
        }
    }

    /** Список чатов внутри сейфа. */
    public static ArrayList<TLRPC.Dialog> vaultDialogs(int account) {
        MessagesController mc = MessagesController.getInstance(account);
        ArrayList<TLRPC.Dialog> out = new ArrayList<>();
        HashSet<Long> ids;
        synchronized (lock) {
            ids = new HashSet<>(set(account));
        }
        if (ids.isEmpty()) {
            return out;
        }
        HashSet<Long> found = new HashSet<>();
        ArrayList<TLRPC.Dialog> all = mc.getAllDialogs();
        for (int i = 0, n = all.size(); i < n; i++) {
            TLRPC.Dialog d = all.get(i);
            if (d != null && !(d instanceof TLRPC.TL_dialogFolder) && ids.contains(d.id)) {
                out.add(d);
                found.add(d.id);
            }
        }
        // чаты, которые ещё не подгружены в список (старые) — показываем заглушкой
        for (Long id : ids) {
            if (found.contains(id)) {
                continue;
            }
            TLRPC.Dialog stub = mc.dialogs_dict.get(id);
            if (stub == null) {
                synchronized (lock) {
                    stub = stubDialogs.get(id);
                }
            }
            if (stub == null) {
                stub = makeStub(mc, id);
                if (stub != null) {
                    synchronized (lock) {
                        stubDialogs.put(id, stub);
                    }
                }
            }
            if (stub != null) {
                out.add(stub);
            }
        }
        return out;
    }

    private static TLRPC.Dialog makeStub(MessagesController mc, long id) {
        if (DialogObject.isEncryptedDialog(id)) {
            return null;
        }
        TLRPC.TL_dialog d = new TLRPC.TL_dialog();
        d.id = id;
        if (id > 0) {
            if (mc.getUser(id) == null) {
                return null;
            }
            d.peer = new TLRPC.TL_peerUser();
            d.peer.user_id = id;
        } else {
            TLRPC.Chat chat = mc.getChat(-id);
            if (chat == null) {
                return null;
            }
            if (ChatObject.isChannel(chat)) {
                d.peer = new TLRPC.TL_peerChannel();
                d.peer.channel_id = -id;
                d.flags = 1;
            } else {
                d.peer = new TLRPC.TL_peerChat();
                d.peer.chat_id = -id;
            }
        }
        return d;
    }

    /** «Частые собеседники» без скрытых чатов. */
    public static ArrayList<TLRPC.TL_topPeer> visibleHints(int account) {
        ArrayList<TLRPC.TL_topPeer> src = MediaDataController.getInstance(account).hints;
        if (open || !hasHidden(account)) {
            return src;
        }
        ArrayList<TLRPC.TL_topPeer> out = new ArrayList<>(src.size());
        for (int i = 0, n = src.size(); i < n; i++) {
            TLRPC.TL_topPeer p = src.get(i);
            if (p == null || p.peer == null || !isHidden(account, MessageObject.getPeerId(p.peer))) {
                out.add(p);
            }
        }
        return out;
    }

    /** id диалога для объекта из поиска (User / Chat / EncryptedChat). */
    public static long objectDialogId(Object obj) {
        if (obj instanceof TLRPC.User) {
            return ((TLRPC.User) obj).id;
        } else if (obj instanceof TLRPC.Chat) {
            return -((TLRPC.Chat) obj).id;
        } else if (obj instanceof TLRPC.EncryptedChat) {
            return DialogObject.makeEncryptedDialogId(((TLRPC.EncryptedChat) obj).id);
        }
        return 0;
    }

    /** Прятать ли объект в обычном (не сейфовом) режиме. */
    public static boolean shouldHideObject(int account, Object obj) {
        return !open && isHidden(account, objectDialogId(obj));
    }

    // ---------- слушатели ----------

    public static void addListener(Listener l) {
        if (!listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void notifyChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            for (Listener l : listeners) {
                try {
                    l.onSafeVaultChanged();
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.dialogsNeedReload);
                }
            }
        });
    }
}
