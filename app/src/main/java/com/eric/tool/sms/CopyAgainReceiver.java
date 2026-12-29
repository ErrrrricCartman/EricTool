package com.eric.tool.sms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 通知上的「再复制一次」：剪贴板被别的内容覆盖后用 */
public class CopyAgainReceiver extends BroadcastReceiver {

    static final String EXTRA_CODE = "code";

    @Override
    public void onReceive(Context context, Intent intent) {
        String code = intent.getStringExtra(EXTRA_CODE);
        if (code != null) Copier.copy(context, code, true);
    }
}
