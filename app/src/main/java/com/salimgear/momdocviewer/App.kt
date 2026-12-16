package com.salimgear.momdocviewer

import android.app.Application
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
    }
}
