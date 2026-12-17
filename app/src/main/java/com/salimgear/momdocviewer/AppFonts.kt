package com.salimgear.momdocviewer

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat

/**
 * v1.8 — Pretendard (SIL OFL 1.1) app font.
 *
 * The theme sets `fontFamily`/`android:fontFamily` to `@font/pretendard` so XML layouts and
 * AppCompat/Material widgets pick up Pretendard (Regular/Medium/Bold weights). Programmatically
 * built TextViews and Buttons use these helpers so they get the same crisp Pretendard faces on
 * every API level (including API 24–25, where framework font resources are not available).
 */
object AppFonts {

    fun regular(context: Context): Typeface =
        safeFont(context, R.font.pretendard_regular)

    fun medium(context: Context): Typeface =
        safeFont(context, R.font.pretendard_medium)

    fun bold(context: Context): Typeface =
        safeFont(context, R.font.pretendard_bold)

    private fun safeFont(context: Context, resId: Int): Typeface =
        try {
            ResourcesCompat.getFont(context, resId) ?: Typeface.DEFAULT
        } catch (_: Throwable) {
            Typeface.DEFAULT
        }
}
