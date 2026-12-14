package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.view.Gravity;
import android.widget.Toast;

import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/**
 * Журнал SafeGram: сюда сохраняются сообщения, которые собеседник УДАЛИЛ или ИЗМЕНИЛ.
 * Хранится в отдельной базе safegram_log.db — она не зависит от чатов Telegram,
 * поэтому записи остаются, даже если чат удалён целиком.
 */
public class SafeLog {

    public static final int TYPE_DELETED = 1;
    public static final int TYPE_EDITED = 2;

    public static class Entry {
        public long rowId;
        public int account;
        public int type;
        public long dialogId;
        public String dialogName;
        public String fromName;
        public int msgId;
        public String oldText;
        public String newText;
        public int msgDate;
        public long eventTime;
    }

    private static Helper helper;

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context c) {
            super(c, "safegram_log.db", null, 2);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS log (id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, type INTEGER, dialog_id INTEGER, dialog_name TEXT, from_name TEXT, msg_id INTEGER, old_text TEXT, new_text TEXT, msg_date INTEGER, event_time INTEGER)");
            db.execSQL("CREATE INDEX IF NOT EXISTS log_dialog ON log(account, dialog_id)");
            createV2(db);
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            createV2(db);
        }

        private void createV2(SQLiteDatabase db) {
            // онлайн-сессии
            db.execSQL("CREATE TABLE IF NOT EXISTS online (id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, user_id INTEGER, start_time INTEGER, end_time INTEGER)");
            db.execSQL("CREATE INDEX IF NOT EXISTS online_user ON online(account, user_id)");
            // последняя замеченная активность
            db.execSQL("CREATE TABLE IF NOT EXISTS activity (account INTEGER, user_id INTEGER, time INTEGER, what TEXT, PRIMARY KEY(account, user_id))");
            // последнее известное состояние профиля и история изменений
            db.execSQL("CREATE TABLE IF NOT EXISTS profile_state (account INTEGER, user_id INTEGER, name TEXT, username TEXT, photo_id INTEGER, PRIMARY KEY(account, user_id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS profile_log (id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, user_id INTEGER, field TEXT, old_value TEXT, new_value TEXT, time INTEGER)");
            db.execSQL("CREATE INDEX IF NOT EXISTS profile_log_user ON profile_log(account, user_id)");
        }
    }

    private static synchronized SQLiteDatabase db() {
        if (helper == null) {
            helper = new Helper(ApplicationLoader.applicationContext);
        }
        return helper.getWritableDatabase();
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("safe_vault", Context.MODE_PRIVATE);
    }

    // ---------- настройки ----------

    public static boolean isEnabled() {
        return ApplicationLoader.applicationContext != null && prefs().getBoolean("log_enabled", true);
    }

    public static void setEnabled(boolean v) {
        prefs().edit().putBoolean("log_enabled", v).apply();
    }

    public static boolean isBannerEnabled() {
        return prefs().getBoolean("log_banner", true);
    }

    public static void setBannerEnabled(boolean v) {
        prefs().edit().putBoolean("log_banner", v).apply();
    }

    // ---------- запись ----------

    /** Короткое описание содержимого сообщения: текст + тип вложения. */
    public static String describe(TLRPC.Message m) {
        if (m == null) {
            return "";
        }
        String text = m.message == null ? "" : m.message;
        if (text.endsWith(SafeVault.LOCAL_EDIT_MARK)) {
            text = text.substring(0, text.length() - SafeVault.LOCAL_EDIT_MARK.length());
        }
        String media = null;
        try {
            if (m.media instanceof TLRPC.TL_messageMediaPhoto) {
                media = "📷 фото";
            } else if (m.media instanceof TLRPC.TL_messageMediaDocument) {
                if (MessageObject.isVoiceMessage(m)) {
                    media = "🎤 голосовое";
                } else if (MessageObject.isRoundVideoMessage(m)) {
                    media = "⭕ кружок";
                } else if (MessageObject.isStickerMessage(m)) {
                    media = "🖼 стикер";
                } else if (MessageObject.isGifMessage(m)) {
                    media = "🎞 GIF";
                } else if (MessageObject.isVideoMessage(m)) {
                    media = "🎬 видео";
                } else {
                    media = "📎 файл";
                }
            } else if (m.media instanceof TLRPC.TL_messageMediaGeo || m.media instanceof TLRPC.TL_messageMediaGeoLive || m.media instanceof TLRPC.TL_messageMediaVenue) {
                media = "📍 геолокация";
            } else if (m.media instanceof TLRPC.TL_messageMediaContact) {
                media = "👤 контакт";
            } else if (m.media instanceof TLRPC.TL_messageMediaPoll) {
                media = "📊 опрос";
            } else if (m.media != null && !(m.media instanceof TLRPC.TL_messageMediaEmpty) && !(m.media instanceof TLRPC.TL_messageMediaWebPage)) {
                media = "📎 вложение";
            }
        } catch (Throwable ignore) {
        }
        if (media == null) {
            return text;
        }
        return text.isEmpty() ? "[" + media + "]" : "[" + media + "] " + text;
    }

    private static String userName(TLRPC.User u) {
        if (u == null) {
            return "";
        }
        String n = UserObject.getUserName(u);
        if (u.username != null && !u.username.isEmpty()) {
            n += " (@" + u.username + ")";
        }
        return n;
    }

    private static String dialogName(int account, long dialogId) {
        MessagesController mc = MessagesController.getInstance(account);
        if (dialogId > 0) {
            return userName(mc.getUser(dialogId));
        }
        TLRPC.Chat c = mc.getChat(-dialogId);
        return c != null && c.title != null ? c.title : String.valueOf(dialogId);
    }

    private static String fromName(int account, TLRPC.Message m) {
        long from = m.from_id != null ? DialogObject.getPeerDialogId(m.from_id) : MessageObject.getDialogId(m);
        if (from == 0) {
            from = MessageObject.getDialogId(m);
        }
        return dialogName(account, from);
    }

    /** Вызывается из очереди базы данных Telegram, ДО того как сообщение будет удалено/перезаписано. */
    public static void log(int account, int type, TLRPC.Message old, String newText) {
        if (old == null || !isEnabled()) {
            return;
        }
        if (old.out) {
            return; // свои сообщения не логируем
        }
        long dialogId = MessageObject.getDialogId(old);
        String oldDesc = describe(old);
        if (type == TYPE_EDITED) {
            String oldText = old.message == null ? "" : old.message;
            if (oldText.endsWith(SafeVault.LOCAL_EDIT_MARK)) {
                oldText = oldText.substring(0, oldText.length() - SafeVault.LOCAL_EDIT_MARK.length());
            }
            if (newText == null || newText.equals(oldText)) {
                return; // поменялись только реакции/просмотры
            }
        }
        if (type == TYPE_DELETED && oldDesc.isEmpty()) {
            oldDesc = "[служебное сообщение]";
        }
        try {
            ContentValues v = new ContentValues();
            v.put("account", account);
            v.put("type", type);
            v.put("dialog_id", dialogId);
            v.put("dialog_name", dialogName(account, dialogId));
            v.put("from_name", fromName(account, old));
            v.put("msg_id", old.id);
            v.put("old_text", oldDesc);
            v.put("new_text", newText);
            v.put("msg_date", old.date);
            v.put("event_time", System.currentTimeMillis());
            db().insert("log", null, v);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** Баннер сверху экрана: «Имя удалил(а): …». */
    public static void showBanner(int account, int type, int count, TLRPC.Message sample, String newText) {
        if (!isBannerEnabled() || sample == null) {
            return;
        }
        long dialogId = MessageObject.getDialogId(sample);
        if (SafeVault.isHidden(account, dialogId) && !SafeVault.isOpen()) {
            return; // чаты из сейфа не светим
        }
        String who = fromName(account, sample);
        String text;
        if (type == TYPE_DELETED) {
            text = count > 1
                    ? "🗑 " + who + " удалил(а) " + count + " сообщ. — сохранено в журнал"
                    : "🗑 " + who + " удалил(а): " + cut(describe(sample));
        } else {
            text = "✏️ " + who + " изменил(а):\nбыло: " + cut(describe(sample)) + "\nстало: " + cut(newText);
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                Toast t = Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_LONG);
                t.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, AndroidUtilities.dp(60));
                t.show();
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static String cut(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }

    // ---------- чтение ----------

    public static ArrayList<Entry> load(int account, long dialogIdOrZero, int limit) {
        ArrayList<Entry> out = new ArrayList<>();
        Cursor c = null;
        try {
            String where = dialogIdOrZero != 0 ? "account = ? AND dialog_id = ?" : "account = ?";
            String[] args = dialogIdOrZero != 0 ? new String[]{String.valueOf(account), String.valueOf(dialogIdOrZero)} : new String[]{String.valueOf(account)};
            c = db().query("log", null, where, args, null, null, "id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.rowId = c.getLong(c.getColumnIndexOrThrow("id"));
                e.account = c.getInt(c.getColumnIndexOrThrow("account"));
                e.type = c.getInt(c.getColumnIndexOrThrow("type"));
                e.dialogId = c.getLong(c.getColumnIndexOrThrow("dialog_id"));
                e.dialogName = c.getString(c.getColumnIndexOrThrow("dialog_name"));
                e.fromName = c.getString(c.getColumnIndexOrThrow("from_name"));
                e.msgId = c.getInt(c.getColumnIndexOrThrow("msg_id"));
                e.oldText = c.getString(c.getColumnIndexOrThrow("old_text"));
                e.newText = c.getString(c.getColumnIndexOrThrow("new_text"));
                e.msgDate = c.getInt(c.getColumnIndexOrThrow("msg_date"));
                e.eventTime = c.getLong(c.getColumnIndexOrThrow("event_time"));
                out.add(e);
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public static void clear(int account) {
        try {
            db().delete("log", "account = ?", new String[]{String.valueOf(account)});
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static void delete(long rowId) {
        try {
            db().delete("log", "id = ?", new String[]{String.valueOf(rowId)});
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    // =====================================================================
    //  Онлайн, активность, история профиля
    // =====================================================================

    private static final DispatchQueue queue = new DispatchQueue("safegram_log");
    private static final java.util.HashMap<String, Long> openSessions = new java.util.HashMap<>(); // key -> row id
    private static final java.util.HashMap<String, String[]> profileCache = new java.util.HashMap<>();

    private static String k(int account, long userId) {
        return account + "_" + userId;
    }

    public static boolean isTrackEnabled() {
        return ApplicationLoader.applicationContext != null && prefs().getBoolean("track_enabled", true);
    }

    public static void setTrackEnabled(boolean v) {
        prefs().edit().putBoolean("track_enabled", v).apply();
    }

    private static boolean isSelfOrService(int account, long userId) {
        return userId == 0 || userId == UserConfig.getInstance(account).clientUserId || userId == 777000;
    }

    /** Обновление статуса «в сети / был в …». */
    public static void onStatus(int account, long userId, TLRPC.UserStatus status) {
        if (status == null || !isTrackEnabled() || isSelfOrService(account, userId)) {
            return;
        }
        final long now = System.currentTimeMillis();
        final boolean online = status instanceof TLRPC.TL_userStatusOnline;
        final long wasOnline = status instanceof TLRPC.TL_userStatusOffline && status.expires > 0 ? status.expires * 1000L : now;
        queue.postRunnable(() -> {
            try {
                String key = k(account, userId);
                SQLiteDatabase d = db();
                Long open = openSessions.get(key);
                if (online) {
                    if (open == null) {
                        ContentValues v = new ContentValues();
                        v.put("account", account);
                        v.put("user_id", userId);
                        v.put("start_time", now);
                        v.put("end_time", 0);
                        openSessions.put(key, d.insert("online", null, v));
                    }
                    saveActivity(d, account, userId, now, "был(а) в сети");
                } else {
                    long end = Math.min(wasOnline, now);
                    if (open != null) {
                        ContentValues v = new ContentValues();
                        v.put("end_time", end);
                        d.update("online", v, "id = ?", new String[]{String.valueOf(open)});
                        openSessions.remove(key);
                    }
                    if (status instanceof TLRPC.TL_userStatusOffline && status.expires > 0) {
                        saveActivity(d, account, userId, end, "был(а) в сети");
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** Человек что-то делал: печатал, записывал голосовое и т.п. Видно даже если «был в сети» скрыт. */
    public static void onActivity(int account, long userId, String what) {
        if (!isTrackEnabled() || isSelfOrService(account, userId)) {
            return;
        }
        final long now = System.currentTimeMillis();
        queue.postRunnable(() -> {
            try {
                saveActivity(db(), account, userId, now, what);
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static void saveActivity(SQLiteDatabase d, int account, long userId, long time, String what) {
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("user_id", userId);
        v.put("time", time);
        v.put("what", what);
        d.insertWithOnConflict("activity", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * Наблюдение за профилем. null / -1 = «неизвестно, не сравнивать».
     */
    public static void observeProfile(int account, long userId, String name, String username, long photoId) {
        if (!isTrackEnabled() || isSelfOrService(account, userId)) {
            return;
        }
        final long now = System.currentTimeMillis();
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase d = db();
                String key = k(account, userId);
                String[] st = profileCache.get(key);
                if (st == null) {
                    Cursor c = d.query("profile_state", new String[]{"name", "username", "photo_id"}, "account = ? AND user_id = ?",
                            new String[]{String.valueOf(account), String.valueOf(userId)}, null, null, null);
                    if (c.moveToFirst()) {
                        st = new String[]{c.getString(0), c.getString(1), String.valueOf(c.getLong(2))};
                    }
                    c.close();
                }
                boolean firstTime = st == null;
                if (st == null) {
                    st = new String[]{null, null, "0"};
                }
                boolean changed = false;
                if (name != null && !name.isEmpty()) {
                    if (st[0] != null && !st[0].equals(name)) {
                        logProfile(d, account, userId, "Имя", st[0], name, now);
                    }
                    if (st[0] == null || !st[0].equals(name)) {
                        st[0] = name;
                        changed = true;
                    }
                }
                if (username != null) {
                    String u = username.isEmpty() ? "(нет)" : "@" + username;
                    if (st[1] != null && !st[1].equals(u)) {
                        logProfile(d, account, userId, "Юзернейм", st[1], u, now);
                    }
                    if (st[1] == null || !st[1].equals(u)) {
                        st[1] = u;
                        changed = true;
                    }
                }
                if (photoId > 0) {
                    long old = 0;
                    try {
                        old = Long.parseLong(st[2]);
                    } catch (Exception ignore) {
                    }
                    if (old != 0 && old != photoId) {
                        logProfile(d, account, userId, "Аватарка", "старая", "новая", now);
                    }
                    if (old != photoId) {
                        st[2] = String.valueOf(photoId);
                        changed = true;
                    }
                }
                profileCache.put(key, st);
                if (changed || firstTime) {
                    ContentValues v = new ContentValues();
                    v.put("account", account);
                    v.put("user_id", userId);
                    v.put("name", st[0]);
                    v.put("username", st[1]);
                    v.put("photo_id", Long.parseLong(st[2]));
                    d.insertWithOnConflict("profile_state", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static void logProfile(SQLiteDatabase d, int account, long userId, String field, String oldV, String newV, long time) {
        ContentValues v = new ContentValues();
        v.put("account", account);
        v.put("user_id", userId);
        v.put("field", field);
        v.put("old_value", oldV);
        v.put("new_value", newV);
        v.put("time", time);
        d.insert("profile_log", null, v);
    }

    /** Удобный вызов из putUser. */
    public static void observeUser(int account, TLRPC.User u) {
        if (u == null || u.min || u.id == 0 || u.bot) {
            return;
        }
        String name = UserObject.isContact(u) ? null : ContactsController.formatName(u.first_name, u.last_name);
        String username = UserObject.getPublicUsername(u);
        long photoId = u.photo instanceof TLRPC.TL_userProfilePhoto ? u.photo.photo_id : -1;
        observeProfile(account, u.id, name, username == null ? "" : username, photoId);
    }

    // ---------- дата регистрации по ID (примерно) ----------

    private static final long[][] ID_DATES = {
            // {user_id, unix time} — опорные точки, между ними линейно
            {0L, 1375315200L},            // 2013-08
            {100000000L, 1422748800L},    // 2015-02
            {200000000L, 1459468800L},    // 2016-04
            {300000000L, 1480550400L},    // 2016-12
            {400000000L, 1501545600L},    // 2017-08
            {500000000L, 1514764800L},    // 2018-01
            {700000000L, 1543622400L},    // 2018-12
            {1000000000L, 1572566400L},   // 2019-11
            {1300000000L, 1593561600L},   // 2020-07
            {1700000000L, 1614556800L},   // 2021-03
            {2147483647L, 1630454400L},   // 2021-09
            {5000000000L, 1633046400L},   // 2021-10
            {5500000000L, 1654041600L},   // 2022-06
            {6000000000L, 1672531200L},   // 2023-01
            {6500000000L, 1693526400L},   // 2023-09
            {7000000000L, 1711929600L},   // 2024-04
            {7500000000L, 1727740800L},   // 2024-10
            {8000000000L, 1743465600L},   // 2025-04
    };

    public static String estimateRegDate(long userId) {
        if (userId <= 0) {
            return "—";
        }
        long t;
        if (userId >= ID_DATES[ID_DATES.length - 1][0]) {
            return "2025 или новее";
        }
        int i = 0;
        while (i < ID_DATES.length - 1 && userId > ID_DATES[i + 1][0]) {
            i++;
        }
        long[] a = ID_DATES[i], b = ID_DATES[Math.min(i + 1, ID_DATES.length - 1)];
        if (b[0] == a[0]) {
            t = a[1];
        } else {
            t = a[1] + (long) ((double) (userId - a[0]) / (b[0] - a[0]) * (b[1] - a[1]));
        }
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("LLLL yyyy", new java.util.Locale("ru"));
        return "≈ " + f.format(new java.util.Date(t * 1000L));
    }

    // ---------- отчёт для окна «Инфо» ----------

    public static String buildReport(int account, long userId) {
        StringBuilder sb = new StringBuilder();
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault());
        Cursor c = null;
        try {
            SQLiteDatabase d = db();
            c = d.query("activity", new String[]{"time", "what"}, "account = ? AND user_id = ?",
                    new String[]{String.valueOf(account), String.valueOf(userId)}, null, null, null);
            if (c.moveToFirst()) {
                sb.append("👁 Последняя активность, замеченная SafeGram:\n").append(fmt.format(new java.util.Date(c.getLong(0)))).append(" — ").append(c.getString(1)).append("\n\n");
            } else {
                sb.append("👁 Активность пока не замечена.\n\n");
            }
            c.close();

            c = d.query("online", new String[]{"start_time", "end_time"}, "account = ? AND user_id = ?",
                    new String[]{String.valueOf(account), String.valueOf(userId)}, null, null, "id DESC", "15");
            if (c.getCount() > 0) {
                sb.append("🟢 Журнал онлайна:\n");
                while (c.moveToNext()) {
                    long st = c.getLong(0), en = c.getLong(1);
                    sb.append("• ").append(fmt.format(new java.util.Date(st))).append(" → ");
                    if (en == 0) {
                        sb.append("сейчас в сети");
                    } else {
                        long min = Math.max(0, (en - st) / 60000);
                        sb.append(new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(en))).append(" (").append(min).append(" мин)");
                    }
                    sb.append("\n");
                }
                sb.append("\n");
            }
            c.close();

            c = d.query("profile_log", new String[]{"field", "old_value", "new_value", "time"}, "account = ? AND user_id = ?",
                    new String[]{String.valueOf(account), String.valueOf(userId)}, null, null, "id DESC", "15");
            if (c.getCount() > 0) {
                sb.append("📝 История профиля:\n");
                while (c.moveToNext()) {
                    sb.append("• ").append(fmt.format(new java.util.Date(c.getLong(3)))).append(" — ").append(c.getString(0)).append(": ")
                            .append(c.getString(1)).append(" → ").append(c.getString(2)).append("\n");
                }
            } else {
                sb.append("📝 Смен имени/юзернейма/аватарки пока не замечено.");
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (c != null && !c.isClosed()) {
                c.close();
            }
        }
        return sb.toString().trim();
    }
}
