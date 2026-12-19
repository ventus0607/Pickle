package com.salimgear.momdocviewer

/**
 * v1.9.0 — 새빛컨설팅 업무 안내(바텀시트)와 카카오톡 상담 · 대표전화 연결에 쓰는 값.
 *
 * 화면에 보여 주는 문구는 strings.xml 에 두고, 여기에는 전화 걸기 주소와 카카오톡 채널 주소만 둔다.
 * (순수 Kotlin 이라 호스트 JVM 단위 테스트에서 그대로 검증할 수 있다.)
 */
object ConsultingInfo {
    const val BRAND_NAME = "새빛컨설팅"
    const val PARTNER_NAME = "태양M&A"

    /** 화면에 보여 주는 대표전화 번호 */
    const val PHONE_DISPLAY = "02-858-0775"

    /** 전화 앱의 다이얼 화면을 번호가 채워진 채로 여는 주소 (자동 발신 아님) */
    const val PHONE_DIAL_URI = "tel:028580775"

    /** 카카오톡 채널 '채팅하기' 주소 */
    const val KAKAO_CHAT_URL = "https://pf.kakao.com/_xgsHlX/chat"

    /** v2.0.0: 새빛노트 블로그 주소 (안내 시트의 ‘📖 새빛노트 블로그 보기’ 버튼) */
    const val BLOG_URL = "https://saebitgrow.com"

    /** v2.0.0: 앱에 기본 내장된 공사업 면허 체크리스트 PDF (assets 안 파일 이름) */
    const val CHECKLIST_ASSET = "새빛컨설팅_공사업면허_체크리스트.pdf"
}
