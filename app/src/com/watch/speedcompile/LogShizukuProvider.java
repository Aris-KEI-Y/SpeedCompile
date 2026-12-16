package com.watch.speedcompile;

import android.os.Bundle;

/**
 * 诊断用：给 ShizukuProvider 加日志，确认服务端到底有没有把 binder call 进来。
 */
public class LogShizukuProvider extends rikka.shizuku.ShizukuProvider {

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        android.util.Log.i("SpeedCompile", "provider.call method=" + method
                + " arg=" + arg
                + " extras=" + (extras == null ? "null" : extras.keySet().toString()));
        try {
            Bundle result = super.call(method, arg, extras);
            android.util.Log.i("SpeedCompile", "provider.call ok, ping=" + rikka.shizuku.Shizuku.pingBinder());
            return result;
        } catch (Throwable t) {
            android.util.Log.e("SpeedCompile", "provider.call failed: " + t, t);
            return null;
        }
    }
}