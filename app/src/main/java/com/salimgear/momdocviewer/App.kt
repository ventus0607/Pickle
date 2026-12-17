package com.salimgear.momdocviewer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // PDFBox-Android needs its fonts/resources unpacked once per process.
        try {
            PDFBoxResourceLoader.init(applicationContext)
        } catch (_: Throwable) {
            // Link extraction simply degrades gracefully if this fails.
        }
        // v1.7.2: 지문 잠금 — 앱 전체가 백그라운드로 내려가면 다음에 돌아올 때 다시 잠근다.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {
                AppLock.onActivityStarted()
            }

            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {
                AppLock.onActivityStopped()
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
