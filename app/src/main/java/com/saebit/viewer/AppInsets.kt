package com.saebit.viewer

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * v2.2.1: 화면 가장자리 시스템 바(상태바·컷아웃·내비게이션 바·키보드) 여백 처리.
 *
 * targetSdk 36(Android 15+)부터 Edge-to-Edge가 강제로 켜지면서 상단 상태바(시간·배터리)와
 * 하단 내비게이션 바 영역까지 레이아웃이 그려져, 첫 화면의 SAEBIT 로고·제목이 상태바에
 * 가려지고 맨 아래 버튼이 내비게이션 바에 붙었다.
 *
 * 모든 Activity가 setContentView 직후 [apply]를 호출해:
 *  - 화면 루트 뷰에 상단(systemBars + displayCutout)과 하단(systemBars + displayCutout, 키보드 IME 포함)만큼
 *    원래 padding에 더해 안전 여백을 준다. (루트 뷰 배경은 그대로 시스템 바 뒤까지 그려진다.)
 *  - 상태바·내비게이션 바를 투명으로 하고, 밝은 배경 위에서 시간·배터리·내비게이션 아이콘이
 *    어둡게(진한 색) 보이도록 icon appearance를 맞춘다.
 *
 * Android 10 이하(API < 30)는 Edge-to-Edge가 강제되지 않아 기존 테마(상태바/내비바 색·밝은 아이콘)가
 * 그대로 동작하므로 건드리지 않는다.
 */
object AppInsets {

    /** 뷰의 원래 padding에 시스템 바 인셋을 더한 결과(px). */
    data class Padding(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * 원래 padding([base])에 시스템 바 인셋을 더한 최종 padding을 계산한다.
     * - 위: 상태바와 디스플레이 컷아웃 중 큰 값
     * - 아래: 내비게이션 바·컷아웃·키보드(IME) 중 큰 값
     * - 좌/우: 가로 회전 시 옆에 붙는 내비게이션 바·컷아웃
     */
    fun paddingFor(
        base: Padding,
        systemBarsLeft: Int,
        systemBarsTop: Int,
        systemBarsRight: Int,
        systemBarsBottom: Int,
        cutoutLeft: Int,
        cutoutTop: Int,
        cutoutRight: Int,
        cutoutBottom: Int,
        imeBottom: Int,
    ): Padding = Padding(
        left = base.left + maxOf(systemBarsLeft, cutoutLeft),
        top = base.top + maxOf(systemBarsTop, cutoutTop),
        right = base.right + maxOf(systemBarsRight, cutoutRight),
        bottom = base.bottom + maxOf(systemBarsBottom, cutoutBottom, imeBottom),
    )

    /** Activity의 화면 루트 뷰에 시스템 바 인셋 처리를 적용한다. setContentView 직후에 호출한다. */
    fun apply(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val root = if (content.childCount > 0) content.getChildAt(0) else content

        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        @Suppress("DEPRECATION")
        run {
            // Android 15+에서는 어차피 무시되는 API지만, Android 11~14에서도 같은 모양이 되도록 투명 처리
            activity.window.statusBarColor = Color.TRANSPARENT
            activity.window.navigationBarColor = Color.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(activity.window, root)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true

        val base = Padding(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val p = paddingFor(
                base = base,
                systemBarsLeft = bars.left,
                systemBarsTop = bars.top,
                systemBarsRight = bars.right,
                systemBarsBottom = bars.bottom,
                cutoutLeft = cutout.left,
                cutoutTop = cutout.top,
                cutoutRight = cutout.right,
                cutoutBottom = cutout.bottom,
                imeBottom = ime.bottom,
            )
            view.setPadding(p.left, p.top, p.right, p.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
