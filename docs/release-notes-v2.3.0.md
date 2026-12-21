새빛 뷰어 **v2.3.0** — 무료 문서 뷰어 위에 **새빛 뷰어 Pro**(Google Play 인앱 결제)를 열고, 릴리스 빌드에 **R8 코드·리소스 축소**를 켜 DEX 난독화 0% 경고(2027-02 기한)를 해소한 버전입니다.

## 무엇이 바뀌었나

### 1) 새빛 뷰어 Pro — Google Play Billing v8
- `com.android.billingclient:billing:8.0.0` 의존성과 (Play Console이 7.1.1 번들을 오류로 막고 8.0.0 이상을 요구 — `billing-ktx:8.0.0` AAR은 Kotlin 2.1 메타데이터라 Kotlin 1.9.24 툴체인에서 읽지 못해, Kotlin 확장이 필요 없는 이 앱은 같은 Play Billing v8의 Java 아티팩트 `billing:8.0.0`을 직접 쓴다) `com.android.vending.BILLING` 권한을 추가했습니다.
- **무료로 그대로 남는 기능**: PDF·한글(HWP·HWPX)·엑셀·워드·TXT·ZIP 열기/보기, 검색·형광펜·메모·펜, 글자 선택 복사, 공유·인쇄, 최근 문서·즐겨찾기, 지문 잠금, 공사업 면허 체크리스트, 새빛컨설팅 업무 안내·카톡 상담.
- **Pro 혜택으로 묶은 고급 도구** (첫 화면 ‘문서 만들기 · 변환’ 타일 4종 + 문서 화면 도장/서명):
  1. 📷 카메라 스캔 → PDF (기울기 자동 보정 · 문서 선명 · 흑백 스캔 필터)
  2. 🖼️ 사진 여러 장 → PDF
  3. 🔤 사진 → 한글(.hwpx) OCR — 표·그래프까지 오프라인 복원
  4. 📑 PDF 합치기 · 원하는 페이지만 추출
  5. ✍️ 전자서명 · 도장 보관함 (저장하고 PDF에 찍기)
- **상품 ID (Play Console 등록과 1:1)**
  - 일회성 평생 이용권 `saebit_pro_lifetime` — ₩19,000
  - 월간 구독 `saebit_pro_monthly` — ₩3,900/월
- **화면 흐름**
  - 첫 화면 헤더 아래 **`PRO 새빛 뷰어 Pro` 배너** — 누르면 언제든 Pro 안내/구매/복원 바텀시트(이미 Pro면 ‘사용 중’ 표시).
  - 미결제 상태에서 Pro 전용 도구를 누르면 **Pro 바텀시트**가 뜨고, 혜택 안내 · 실결제 가격 표시(Play에서 `formattedPrice` 조회, 실패 시 기본가 ₩19,000 / ₩3,900/월) · **평생 이용권** · **월간 구독** · **구매 복원** · **이 기능 이번만 체험해 보기**(기능마다 1회, 설치에 저장)를 제공합니다.
  - 결제 완료(`PURCHASED`)를 확인하면 즉시 `ProEntitlement.grant(plan)`로 권한을 열고, 아직 `acknowledge`되지 않은 구매는 `acknowledgePurchase()`로 확인해 3일 뒤 자동 환불을 막습니다. 승인 대기(`PENDING`)는 안내만 하고, 사용자 취소는 조용히 돌아옵니다.
  - 구매 복원은 INAPP·SUBS를 모두 조회해 살아 있는 구매가 있으면 Pro를 다시 열고, 없으면 “복원할 Pro 구매를 찾지 못했어요”를 안내합니다.
- **새 파일**: `ProEntitlement.kt`(상품 카탈로그·기능 ID·권한/체험 상태·구매 판정 규칙) · `ProBilling.kt`(Billing v8 래퍼) · `ProSheet.kt`(ProGate·바텀시트) · `res/layout/view_pro_sheet.xml` · `res/drawable/bg_pro_badge.xml`.

### 2) R8 난독화 · 리소스 축소 (릴리스)
- `app/build.gradle.kts` release 블록: `isMinifyEnabled = true`, `isShrinkResources = true`.
- `app/proguard-rules.pro`를 라이브러리별로 정리해 keep 규칙을 넣었습니다.
  - 앱 진입점(Activity·App·PenBridge) · 커스텀 뷰 생성자 · `@JavascriptInterface` · Parcelable/Serializable
  - PDFBox-Android(`com.tom_roush.pdfbox.**`, SecurityHandler 리플렉션)
  - hwplib(`kr.dogfoot.hwplib.**` — 내부 재패키징 Apache POI 포함)
  - ML Kit 한국어 OCR(`com.google.mlkit.**`, `mlkit_vision_text_common`, `mlkit_vision_text_bundled_common`, `native <methods>`, proto 필드)
  - Google Play Billing v8(`com.android.vending.billing.**`, `com.android.billingclient.**`, `com.google.android.gms.internal.play_billing.**`)
  - Gson · kotlinx.serialization 리플렉션 대비 규칙, AndroidX/Material
  - 어노테이션·시그니처·InnerClasses 등 메타데이터 속성 유지, `SourceFile` 이름만 유지
- 결과: mapping.txt 369,364줄 · `com.saebit.viewer.ProBilling → g3`, `HwpxParser → e1` 등 앱 코드는 난독화되고, `HWPReader`·`PDDocument`·`TextRecognizer`·`BillingClient` 등 keep 클래스는 DEX에 원래 이름으로 남았습니다. Release APK **30.4MB**(v2.2.1 34.5MB 대비 약 4MB 감소).

### 3) 버전
- `versionCode 21`, `versionName "2.3.0"` (Play Console이 삭제된 번들의 버전 코드 20을 재사용하지 못하게 해 21로 올림).

## 확인한 것
- 단위 테스트 **245개 전부 통과** (`./gradlew testDebugUnitTest`) — 기존 233개 + 신규 `V23ProTest` 12개
  - `V23ProTest`: 상품 ID·가격 기본값, 권한 부여/해제, 기능별 1회 체험, 구매 판정 규칙(평생>월간, PENDING·타사 상품 무시, 미확인 구매 acknowledge 대상), BILLING 권한, R8/keep 규칙, 고급 도구 4종+도장 잠금 배선, 무료 기능 유지, 바텀시트 레이아웃·문자열, 빌링 래퍼 API
  - 기존 `V21FeaturesTest`·`V221SystemBarsTest`의 버전 확인값을 20 / 2.3.0으로 갱신
- 빌드 (메모리 제약 때문에 `-Dorg.gradle.jvmargs="-Xmx880m -XX:MaxMetaspaceSize=256m -XX:ReservedCodeCacheSize=128m"`로 실행)
  - `assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (고정 키 `fixed`, R8 minify·shrinkResources 적용)
  - `bundleRelease -PplayUpload` → Play 업로드용 AAB (키 `CN=Saebit Consulting`, 볼트 named secret `SAEBIT_PLAY_UPLOAD_KEYSTORE`)
- 서명·버전
  - APK: `aapt2 dump badging` → `com.saebit.viewer` **versionCode 21 / versionName 2.3.0**, targetSdk 36, `com.android.vending.BILLING` 권한 표시. `apksigner verify --print-certs` SHA-256 **`1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`** (고정 키 그대로 → 덮어쓰기 설치 가능)
  - AAB: `jarsigner -verify` → `jar verified`, 인증서 `CN=Saebit Consulting, OU=Saebit Viewer, O=Saebit Consulting, L=Seoul, ST=Seoul, C=KR`
- 산출물
  - `work/SaebitViewer-v2.3.0.apk` · 30,374,699 bytes · SHA-256 `a60ce3f03ba324badf6b18cae83a3e312341419f8189807c545ea854a13a51b8`
  - `work/play-store-assets/SaebitViewer-v2.3.0-vc20-com.saebit.viewer-play-signed.aab` · 22,708,890 bytes · SHA-256 `5d89664120d7a8edd672afc1a5418e99f7d551d7796d2ad967fbdc442d68132f`

## 참고
- 이 환경에는 폰·에뮬레이터가 없어 **실기기 결제 시트·화면 렌더링은 확인하지 못했습니다.** 코드·단위 테스트·R8 빌드·서명으로만 검증했습니다. 실기기에서 결제/복원/화면 이상이 있으면 화면 캡처를 주시면 바로 맞추겠습니다.
- R8 적용으로 일부 기능이 실기기에서만 드러나는 문제가 있을 수 있어, Play 비공개 테스트(Alpha)에서 먼저 확인하는 것을 권장합니다.
