package com.eric.tool.sms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.UUID;

/** 收到短信 → 取验证码 → 复制到系统剪贴板，打开了「自动发送给 agent」时再发到中转服务。短信全文不保存、不记日志。 */
public class SmsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        boolean copy = Prefs.isEnabled(context);
        boolean relay = Prefs.isRelayOn(context);
        if (!copy && !relay) return;

        SmsMessage[] parts;
        try {
            parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        } catch (RuntimeException e) {
            return;
        }
        if (parts == null || parts.length == 0) return;

        // 长短信会拆成几段，按顺序拼起来
        StringBuilder body = new StringBuilder();
        String from = null;
        for (SmsMessage m : parts) {
            if (m == null) continue;
            if (from == null) from = m.getDisplayOriginatingAddress();
            String s = m.getDisplayMessageBody();
            if (s != null) body.append(s);
        }

        String code = CodeExtractor.extract(body.toString());
        if (code == null) return;
        if (copy) Copier.copyAndNotify(context, code, from);
        if (relay) relay(context.getApplicationContext(), code, from, body.toString());
    }

    private void relay(Context context, String code, String from, String text) {
        String id = UUID.randomUUID().toString();
        String form = Relay.form(id, code, from, text, System.currentTimeMillis());
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                String error = Relay.send(Prefs.relayUrl(context), form);
                Prefs.setRelayResult(context, error);
                if (error != null) RelayJob.schedule(context, id, form);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
