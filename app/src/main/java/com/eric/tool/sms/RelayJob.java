package com.eric.tool.sms;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.PersistableBundle;

/** 第一次没发出去时，等有网络了再重试；超过 5 分钟验证码多半已失效，就放弃 */
public class RelayJob extends JobService {

    private static final long GIVE_UP_MS = 5 * 60 * 1000L;
    private static final long RETRY_MS = 10 * 1000L;

    static void schedule(Context context, String id, String form) {
        JobScheduler js = context.getSystemService(JobScheduler.class);
        if (js == null) return;
        PersistableBundle extras = new PersistableBundle();
        extras.putString("form", form);
        extras.putLong("created", System.currentTimeMillis());
        js.schedule(new JobInfo.Builder(id.hashCode(), new ComponentName(context, RelayJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(RETRY_MS, JobInfo.BACKOFF_POLICY_LINEAR)
                .setExtras(extras)
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        String form = params.getExtras().getString("form");
        long age = System.currentTimeMillis() - params.getExtras().getLong("created");
        // 等重试期间开关被关掉了，也不再发
        if (form == null || age > GIVE_UP_MS || !Prefs.isRelayOn(this)) return false;
        new Thread(() -> {
            String error = Relay.send(Prefs.relayUrl(this), form);
            Prefs.setRelayResult(this, error);
            jobFinished(params, error != null);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
