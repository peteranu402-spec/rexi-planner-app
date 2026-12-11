package com.rexi.planner;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * "Today's focus" notification, twice a day (morning and evening by default), with Strivo's own chime.
 * The sound is fixed on purpose: there is no setting for it.
 */
final class DailyQuote {
    static final String ACTION = "com.rexi.planner.DAILY_FOCUS";
    private static final int RC = 900010;
    private static final int NOTIF_ID = 7101;
    /** New channel id: Android never changes the sound of an existing channel, so the chime needs a fresh one. */
    private static final String CHANNEL = "daily_focus_chime";
    private static final String OLD_CHANNEL = "daily_focus";
    /** Default times when the page sends none: 7:00 AM and 6:30 PM. */
    private static final int[][] DEFAULT_TIMES = {{7, 0}, {18, 30}};

    private DailyQuote() {}

    private static JSONObject cfg(Context c) {
        try {
            JSONObject s = new JSONObject(AlarmStore.schedule(c));
            return s.optJSONObject("focusQuote");
        } catch (JSONException e) {
            return null;
        }
    }

    private static int[][] times(JSONObject q) {
        JSONArray t = q == null ? null : q.optJSONArray("times");
        if (t == null || t.length() == 0) return DEFAULT_TIMES;
        int[][] out = new int[t.length()][2];
        for (int i = 0; i < t.length(); i++) {
            JSONArray hm = t.optJSONArray(i);
            out[i][0] = hm == null ? 7 : hm.optInt(0, 7);
            out[i][1] = hm == null ? 0 : hm.optInt(1, 0);
        }
        return out;
    }

    private static PendingIntent pending(Context c, int flags) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(ACTION);
        return PendingIntent.getBroadcast(c, RC, i, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Schedules the next of today's / tomorrow's focus times (or cancels when turned off). */
    static void schedule(Context context) {
        Context c = context.getApplicationContext();
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        JSONObject q = cfg(c);
        PendingIntent old = pending(c, PendingIntent.FLAG_NO_CREATE);
        if (old != null) am.cancel(old);
        if (q == null || !q.optBoolean("on", true)) return;

        long now = System.currentTimeMillis(), next = Long.MAX_VALUE;
        for (int[] hm : times(q)) {
            Calendar when = Calendar.getInstance();
            when.set(Calendar.HOUR_OF_DAY, hm[0]);
            when.set(Calendar.MINUTE, hm[1]);
            when.set(Calendar.SECOND, 0);
            when.set(Calendar.MILLISECOND, 0);
            if (when.getTimeInMillis() <= now + 30_000L) when.add(Calendar.DAY_OF_MONTH, 1);
            next = Math.min(next, when.getTimeInMillis());
        }

        PendingIntent pi = pending(c, PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
                return;
            }
        } catch (SecurityException ignored) {
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
    }

    private static void ensureChannel(Context c, NotificationManager nm) {
        try {
            if (nm.getNotificationChannel(OLD_CHANNEL) != null) nm.deleteNotificationChannel(OLD_CHANNEL);
        } catch (Exception ignored) {
        }
        if (nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Today's focus", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Your focus message in the morning and the evening");
        Uri sound = Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.focus_chime);
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        ch.setSound(sound, aa);
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 120, 80, 120});
        nm.createNotificationChannel(ch);
    }

    /** Posts the focus message with a greeting for the time of day. */
    static void show(Context context) {
        Context c = context.getApplicationContext();
        JSONObject q = cfg(c);
        if (q == null || !q.optBoolean("on", true)) return;
        JSONArray list = q.optJSONArray("quotes");
        if (list == null || list.length() == 0) return;
        Calendar now = Calendar.getInstance();
        boolean evening = now.get(Calendar.HOUR_OF_DAY) >= 12;
        int day = now.get(Calendar.DAY_OF_YEAR);
        // The evening message is a different line from the morning one.
        int idx = (day + (evening ? list.length() / 2 : 0)) % list.length();
        String line = list.optString(idx, "").replaceAll("[“”„«»\"]", "").trim();
        if (line.isEmpty()) return;
        String name = q.optString("name", "").trim();

        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        ensureChannel(c, nm);
        Intent open = new Intent(c, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 5, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String hello = evening ? "Good evening" : "Good morning";
        String title = name.isEmpty() ? hello : hello + ", " + name;
        String body = (evening ? "Tonight's focus: " : "Today's focus: ") + line;
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setColor(0xFFC4572F)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(NOTIF_ID, n);
        } catch (SecurityException ignored) {
            // notifications not allowed
        }
    }
}
