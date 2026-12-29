package com.eric.tool.sms;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;

import com.eric.tool.R;

/** 写系统剪贴板 + 发一条安静的通知（显示验证码，带「再复制一次」） */
final class Copier {

    private static final String CHANNEL = "codes";
    private static final int NOTIFY_ID = 1;
    /** 通知 5 分钟后自动消失，验证码一般也就这么久有效 */
    private static final long NOTIFY_TIMEOUT_MS = 5 * 60 * 1000L;

    private Copier() {
    }

    /**
     * 写进系统剪贴板。任何输入法（讯飞、搜狗、Gboard…）都从这里读。
     * 不加「敏感内容」标记，否则输入法和系统预览会把验证码显示成圆点。
     *
     * @param toast 是否自己弹提示。Android 13 起系统复制时会自己弹预览，就不再重复弹。
     */
    static boolean copy(Context context, String code, boolean toast) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("验证码", code));
        } catch (RuntimeException e) {
            return false;
        }
        if (toast && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, "验证码 " + code + " 已复制", Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    static void copyAndNotify(Context context, String code, String from) {
        boolean ok = copy(context, code, true);
        Prefs.setLast(context, from, System.currentTimeMillis());
        if (Prefs.isNotifyEnabled(context) || !ok) notify(context, code, from, ok);
    }

    private static void notify(Context context, String code, String from, boolean copied) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "验证码", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("复制验证码后显示一条通知，可以再复制一次");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }

        Intent again = new Intent(context, CopyAgainReceiver.class).putExtra(CopyAgainReceiver.EXTRA_CODE, code);
        PendingIntent pi = PendingIntent.getBroadcast(context, 0, again,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(context, SmsActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE);

        String title = (copied ? "已复制验证码 " : "验证码 ") + code;
        String text = (from == null || from.isEmpty() ? "" : "来自 " + from + " · ")
                + (copied ? "直接粘贴即可" : "自动复制失败，点「复制」");

        Notification n = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_code)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(NOTIFY_TIMEOUT_MS)
                .setCategory(Notification.CATEGORY_STATUS)
                .addAction(new Notification.Action.Builder(null, copied ? "再复制一次" : "复制", pi).build())
                .build();
        try {
            nm.notify(NOTIFY_ID, n);
        } catch (SecurityException ignored) {
            // 没有通知权限就算了，剪贴板已经写好
        }
    }
}
