package com.naachi.eigolog;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** 通信が戻ったら未送信の記録を送る */
public class SyncJob extends JobService {
    static void schedule(Context c) {
        if (!Store.online(c)) return; // シート連携の設定前は端末に貯めておく
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(1, new ComponentName(c, SyncJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setBackoffCriteria(60000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
    }
    @Override public boolean onStartJob(JobParameters jp) {
        new Thread(() -> { boolean a = Store.flush(this), b = Store.upload(this); jobFinished(jp, !(a && b)); }).start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters jp) { return true; }
}
