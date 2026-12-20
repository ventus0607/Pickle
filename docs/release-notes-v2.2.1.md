새빛 뷰어 **v2.2.1** — 휴대폰 상단 상태바(시간·배터리)와 하단 내비게이션 바 영역에 화면이 겹치던 문제(Edge-to-Edge)를 고치고, 첫 화면 **`한글(HWP·HWPX)` 버튼 글자가 `…`로 잘리던 문제**를 다듬은 버전입니다. 기능은 v2.2.0과 같고 화면 여백만 바로잡았습니다.

## 무엇이 바뀌었나

### 1) 상하단 시스템 바 여백 (모든 화면)
- 원인: `targetSdk 36`(Android 16)부터 Android 15+ 기기에서 **Edge-to-Edge가 강제 적용**되어, 화면 레이아웃이 맨 위 상태바(시간·배터리·카메라 컷아웃)와 맨 아래 내비게이션 바(제스처 막대·3버튼) 영역까지 그려졌습니다. 그 결과 첫 화면 맨 위의 **SAEBIT 풀 로고·‘새빛 문서 뷰어’ 제목·지문 잠금 버튼**이 상태바에 가려지고, 맨 아래 버튼들은 내비게이션 바에 붙거나 가렸습니다.
- 새 파일 `AppInsets.kt`가 모든 Activity의 화면 루트 뷰에 시스템 바 인셋만큼 **안전 여백(padding)**을 더합니다.
  - 위: 상태바(`systemBars.top`)와 디스플레이 컷아웃(`displayCutout.top`) 중 큰 값
  - 아래: 내비게이션 바·컷아웃·**키보드(IME)** 중 큰 값 — 키보드가 올라오면 키보드 높이만큼 콘텐츠가 줄어듭니다.
  - 좌/우: 가로 회전 시 옆에 붙는 내비게이션 바·컷아웃
  - 화면 루트 뷰의 **원래 padding은 보존**하고 인셋만 더하며, 루트 배경은 시스템 바 뒤까지 그대로 그려집니다.
- 상태바·내비게이션 바를 투명으로 바꾸고, 밝은 배경(`#F3F6FB`·흰색) 위에서 **시간·배터리·내비게이션 아이콘이 어둡게** 보이도록 `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars`를 `true`로 맞췄습니다.
- Android 10 이하(API < 30)는 Edge-to-Edge가 강제되지 않아 기존 테마(상태바/내비바 색·밝은 아이콘)가 그대로 동작하므로 건드리지 않았습니다.
- 적용한 화면 (7개 Activity 전부):
  - `MainActivity` — 첫 화면(로고 헤더·문서 열기·타일·최근 문서·지문 잠금 오버레이)
  - `DocumentActivity` — 문서 뷰어(상단 제목 바·PDF/웹 문서·하단 도구줄·잠금 오버레이)
  - `PhotoPickerActivity` — 사진 선택 격자
  - `PhotoOrderActivity` — 사진 보정·순서 화면
  - `ScanCaptureActivity` — 카메라 연속 스캔 화면
  - `OcrReviewActivity` — 글자 추출(OCR) 결과 편집 화면
  - `PdfToolsActivity` — PDF 합치기·페이지 빼기 화면
- `MainActivity`·`DocumentActivity`에는 `android:windowSoftInputMode="adjustResize"`를 명시해 검색 입력칸에 키보드가 올라올 때도 IME 인셋이 전달되게 했습니다.

### 2) 첫 화면 `한글(HWP·HWPX)` 버튼 말줄임표 제거
- 원인: 반쪽 폭 버튼(약 155~175dp)에 `📝 한글(HWP·HWPX) 파일 열기` 한 줄(15sp)이 들어가지 않아 `📝 한글(HWP·HWPX) …`처럼 잘렸습니다.
- 문자열을 두 줄로 나눴습니다 — **`📝 한글(HWP·HWPX)` / `파일 열기`** — 글씨를 15sp → **14sp**로 소폭 줄이고 좌우 여백을 6dp → 4dp로 조정해, 좁은 화면(360dp 폭)에서도 두 줄 모두 말줄임표 없이 온전히 보입니다. 옆의 `📂 모든 파일 열기` 버튼도 같은 14sp로 맞춰 두 버튼 높이(54dp)와 글자 크기가 같습니다.

## 확인한 것

- 단위 테스트 **233개 전부 통과** (`./gradlew testDebugUnitTest`) — 기존 227개 + 신규 `V221SystemBarsTest` 6개
  - `V221SystemBarsTest`: 인셋 → padding 계산(상태바+컷아웃, 내비게이션 바+IME, 가로 회전 좌우, 원래 padding 보존), 7개 Activity 모두 `AppInsets.apply(this)` 배선, `activity_main.xml`의 HWPX 버튼 두 줄·14sp·singleLine 해제, 문자열 두 줄, versionCode 19 / versionName 2.2.1
  - 기존 `V21FeaturesTest`의 버전 확인값을 19 / 2.2.1로 갱신
- 빌드
  - `assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (고정 키 `fixed`)
  - `bundleRelease -PplayUpload` → Play 업로드용 AAB (키 `CN=Saebit Consulting`, 볼트 `SAEBIT_PLAY_UPLOAD_KEYSTORE`)
- 서명·버전
  - APK: `aapt2 dump badging` → `com.saebit.viewer` **versionCode 19 / versionName 2.2.1**, minSdk 24 / targetSdk 36, `apksigner verify --print-certs` SHA-256 **`1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`** (고정 키 그대로 → 덮어쓰기 설치 가능)
  - AAB: `jarsigner -verify` → `jar verified`, 인증서 `CN=Saebit Consulting, OU=Saebit Viewer, O=Saebit Consulting, L=Seoul, ST=Seoul, C=KR`
- 산출물
  - `downloads/SaebitViewer-v2.2.1.apk` · 34,528,785 bytes · SHA-256 `9e4b004e54446b2c638ca4f5078704ce249a75ed0a1c5ad0dcbd20f46b96e6fc` (ABI: arm64-v8a, armeabi-v7a)
  - `work/play-store-assets/SaebitViewer-v2.2.1-vc19-com.saebit.viewer-play-signed.aab` · 23,615,948 bytes · SHA-256 `97025532641ae1256b7dae85f4ab6352a45bd733441dd74ef28ca743911786e7`

## 참고
- 이 환경에는 폰·에뮬레이터가 없어 실제 화면 렌더링은 단위 테스트·빌드로만 검증했습니다. 실기기에서 여백이 어색한 화면이 있으면 화면 캡처를 주시면 바로 맞추겠습니다.
- v2.2.0의 OCR 표·그래프 복원, v2.1.0의 카메라 연속 스캔·UI 리뉴얼·풀 로고 등 기존 기능은 그대로입니다.

## Play Console 제출 (2026-12-20 13:56 KST)
- **비공개 테스트 - Alpha**(trackId 4700880485932370254): `새 버전 만들기` → AAB `SaebitViewer-v2.2.1-vc19-com.saebit.viewer-play-signed.aab` 업로드 → 출시명 `v2.2.1 (19)`, 출시 노트 한국어(상태바·내비게이션 바 겹침 수정, 모든 화면 상하단 안전 여백·어두운 상태바 아이콘, 한글(HWP·HWPX) 버튼 두 줄) → 단계적 출시 100% → 저장.
  - 버전 검토: **오류 0 · 경고 2개**(가독화 파일 없음, 네이티브 디버그 기호 없음 — 둘 다 비차단). 신규 설치 크기 19.3MB(이전 대비 +510B), 다운로드 시간 10초, ABI 2개(arm64-v8a, armeabi-v7a), 지원 기기 변동 없음(휴대폰 12,704·태블릿 6,987·TV 7·차량 26·Desktop 77·Android XR 2).
- **제출**: 게시 개요 → `검토를 위해 변경사항 1개 제출` → **제출 ID 4 · 2026-12-20 13:56 KST · 비공개 테스트 - Alpha · 상태 "검토 중"** (증빙: `work/play-store-assets/evidence/play-submission-4-v221-2026-12-20-135625.png`).
- 트랙 상태: 활성 / 최신 **v2.2.1 (19) 검토 중** / 이전 **v2.2.0 (18) 출시됨**(제출 ID 3, 2026-12-20 07:26 KST 게시 — 선택한 테스터에게 제공 중 확인).
