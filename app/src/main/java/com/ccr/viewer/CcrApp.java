package com.ccr.viewer;

import android.app.Application;

/**
 * Application 入口：尽早初始化崩溃日志。
 *
 * 放在 MainActivity 里初始化会漏掉 Activity 创建之前的崩溃
 * （例如冷启动阶段后台线程先崩），Application.onCreate 是全进程最早的应用代码。
 */
public class CcrApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.init(this);
    }
}