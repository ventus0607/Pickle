새빛 뷰어 **v2.1.0** — 카메라 서류 연속 스캔 → 보정 → PDF, 사진·스캔 글자 추출(OCR) → 한글(`.hwpx`) 자동 생성, `SAEBIT CONSULTING` 글자까지 들어간 풀 로고로 아이콘·첫 화면 통일, 그리고 첫 화면·도구 화면 UI 리뉴얼을 담은 버전입니다.

## 무엇이 바뀌었나

### 1) 로고 · 앱 아이콘 통일 — `SAEBIT CONSULTING` 풀 로고
- 워크스페이스의 원본 풀 로고(`logo-full.png` — 문양 아래 `SAEBIT CONSULTING` 글자 포함)를 기준으로 다시 만들었습니다.
- **런처 아이콘(레거시·원형·적응형 전경, mdpi~xxxhdpi 전 해상도)**, **Play 스토어 아이콘 512×512**, **첫 화면 왼쪽 맨 위 헤더 로고**가 모두 같은 풀 로고로 통일됩니다.
- 헤더 로고는 흰 바탕을 투명하게 처리해 홈 화면의 옅은 회색 바탕 위에서도 흰 네모가 보이지 않게 했습니다.
- 생성 스크립트: `work/logo-v21/make_logo_assets.py`, `work/logo-v21/make_ui_icons.py`

### 2) UI 전면 리뉴얼 — 깔끔한 카드형 홈 화면
- **첫 화면**을 섹션별 카드로 정리했습니다.
  - 헤더: 풀 로고 + `새빛 문서 뷰어` + 부제(`PDF · 한글 · 엑셀 · 워드 · 스캔`) + 지문 잠금 칩
  - 새빛컨설팅 브랜드 바(카톡 상담) — 그대로 유지
  - **`문서 열기`**: 큰 파란 `📄 PDF 파일 열기` + 나란한 연한 파랑 버튼 `📝 한글(HWP·HWPX) 파일 열기`, `📂 모든 파일 열기`
  - **`문서 만들기 · 변환`**: 2×2 타일 카드 + 전용 아이콘(`ic_ui_*.png`)
    - `카메라 스캔` — 서류를 연달아 찍어 PDF로
    - `사진 → PDF` — 여러 장 보정해 한 PDF로
    - `글자 추출 → 한글` — 사진 속 글자를 .hwpx로
    - `PDF 합치기 · 빼기` — 합치거나 원하는 쪽만 남기기
  - `공사업 면허 체크리스트` 가로 카드(기본 내장 3쪽)
  - 최근에 본 문서(검색·⭐·✕, 흰 카드 목록)
- **문서 보기 화면**: 상단 바·하단 도구줄을 흰 바탕 + 파랑/회색 글자로 바꿔 모든 화면이 같은 톤(밝은 회색 배경 `#F3F6FB`, 흰 카드, 연한 테두리)으로 이어집니다. 상태 표시줄도 밝은 배경(어두운 아이콘)으로 변경.
- **PDF 도구·사진 선택·보정/순서·상담 시트** 화면도 같은 흰 상단 바·둥근 카드 디자인으로 정리했습니다.

### 3) 📷 카메라 서류 연속 스캔 → 보정 → PDF
- 첫 화면 **`카메라 스캔`** 타일 → **문서 스캔 화면**(`ScanCaptureActivity`)
  - `📷 카메라로 찍기`로 시스템 카메라를 열어 한 장씩 찍고, 찍은 사진이 아래 띠에 번호와 함께 차례로 쌓입니다.
  - `📷 다음 장 찍기`로 **1장~여러 장 연속 촬영**, `✕`로 찍은 사진을 뺄 수 있습니다.
  - `🖼️ 갤러리에서 추가`로 휴대폰 사진을 같은 목록에 이어 붙일 수 있습니다.
  - `완료 (N장) · 보정/순서` → **보정 · 순서 화면**(`PhotoOrderActivity`)
- **보정 필터** (`ScanFilter`):
  - `원본` — 손대지 않은 사진 그대로
  - `문서 선명` — **기울기 자동 보정(±8°)** → 종이/글자 밝기 범위 펴기(레벨) → 약한 샤프닝
  - `흑백 스캔` — **기울기 자동 보정** → Otsu 문턱값 기반 흑백 이진화(글자 또렷·그림자/조명 얼룩 보정)
- 필터를 고르면 목록 썸네일이 바로 바뀌어 결과를 눈으로 확인하며 고를 수 있고, **같은 필터가 PDF의 실제 페이지에도 적용**됩니다. 사진별 위/아래 순서·90° 회전·빼기·돋보기 확인은 기존 그대로.
- `PDF 만들기 (N장)` → 한 장이 A4 한 쪽에 들어가는 PDF를 만들어 뷰어로 열고, 뷰어의 공유·인쇄·저장을 그대로 쓸 수 있습니다.
- **갤러리에서 여러 장 고르는 길**(`사진 → PDF` 타일 → 사진 선택)도 같은 보정·순서 화면을 거칩니다.

### 4) 🔤 사진·스캔 글자 추출(OCR) → 한글(`.hwpx`) 자동 생성
- **엔진**: Google ML Kit Text Recognition **Korean bundled** (`com.google.mlkit:text-recognition-korean:16.0.1`) — 한국어 모델이 앱에 포함돼 **인터넷 없이도 기기에서** 한글·영문·숫자를 읽습니다. (모델·네이티브 OCR 파이프라인이 함께 들어가 Play 신규 설치 크기는 19.2MB, GitHub APK는 34.5MB입니다. 네이티브 라이브러리는 실제 휴대폰용 **arm64-v8a · armeabi-v7a** 두 ABI만 넣고 x86/x86_64 에뮬레이터용은 빼며, hwplib이 함께 가져오는 BouncyCastle PQC 시험용 리소스(4MB)는 패키징에서 제외했습니다.)
- 첫 화면 **`글자 추출 → 한글`** 타일 → `📷 카메라로 찍어 글자 추출` 또는 `🖼️ 갤러리 사진에서 글자 추출`
  - 카메라는 위 연속 촬영 화면을 `글자 인식 (N장)` 모드로 쓰고, 갤러리는 앱 안 사진 선택 화면(최신순 격자·돋보기)을 그대로 씁니다.
- **글자 추출 결과 화면**(`OcrReviewActivity`)
  - 쪽마다 사진 미리보기 + **고칠 수 있는 글자 상자**를 보여 줍니다. 틀린 글자는 눌러서 고치면 됩니다. (고친 쪽은 줄 단위 문단으로 만들어집니다.)
  - 그대로 둔 쪽은 **표 자동 인식**: 단어 사이 간격이 넓은 줄이 이어지면 표로 묶고, 단어 위치를 열로 묶어 칸을 채웁니다. 줄 사이가 넓으면 빈 문단으로 단락을 살리고, 첫 줄이 크면 소제목으로 처리합니다.
- **`한글(.hwpx)로 만들기`** → `HwpxWriter`가 한컴오피스 빈 문서 뼈대(`assets/hwpx_skeleton.hwpx`)를 바탕으로 표준 HWPX ZIP 패키지를 만듭니다.
  - `mimetype`(`application/hwp+zip`)을 **압축 없이 첫 항목으로**, `version.xml`, `META-INF/container.xml`, `Contents/content.hpf`, `Contents/header.xml`(글자·문단 모양, 표 테두리 추가), `Contents/section0.xml`(문단·표), `Preview/PrvText.txt` 포함
  - 제목·소제목·본문·표 머리글 글자 모양, 표 테두리/배경, A4 쪽 여백, 쪽 넘침 시 `pageBreak`, 여러 쪽은 쪽마다 새 쪽 시작
  - 결과: `글자추출-YYYYMMDD-HHmm.hwpx` → **열어보기 / 공유 / 폰에 저장**을 고를 수 있고, 앱 뷰어로 열면 표·글자가 그대로 보입니다.
- **왕복 검증**: `HwpxWriterTest`가 문단·표·특수문자·쪽 나눔이 담긴 문서를 HWPX로 쓴 뒤, 직접 만든 `HwpxParser.parseZip`으로 다시 열어 글자·표·쪽 나눔이 살아 있는지 확인합니다. 실제 한컴 샘플(`FormattingShowcase.hwpx`)의 `charPr`/`<hh:bold/>` 구조와 같은 형식으로 생성합니다.

## 확인한 것

- 단위 테스트 **219개 전부 통과** (`./gradlew testDebugUnitTest`)
  - `HwpxWriterTest` (8): HWPX ZIP 규격(mimetype 첫 항목·STORED)·필수 항목·`HwpxParser` 왕복(글자·표·pageBreak·특수문자), header의 charPr/paraPr/borderFill 추가, 빈 문서, `OcrLayout` 표 감지·문단·쪽 나눔·편집 반영, `ScanFilterMath`(레벨·Otsu·히스토그램), 기울기 감지(합성 5° 문서 → -5°), XML 이스케이프
  - `V21FeaturesTest` (8): 버전 2.1.0/17·ML Kit Korean bundled 의존성, 풀 로고 아이콘·헤더 로고·Play 512 아이콘 해상도/세로형 확인, 홈 화면 새 타일·그룹 라벨·기존 배치 유지, 연속 촬영·갤러리·완료 연결, 필터·PDF 반영, OCR→HWPX·공유·저장·열기 연결, 모든 레이아웃 리소스 참조 무결성, 매니페스트 선언
- 빌드
  - `assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (고정 키 `fixed`)
  - `bundleRelease -PplayUpload` → Play 업로드용 AAB (키 `CN=Saebit Consulting`, 볼트 `SAEBIT_PLAY_UPLOAD_KEYSTORE`)
- 서명·버전
  - APK: `aapt2 dump badging` → `com.saebit.viewer` **versionCode 17 / versionName 2.1.0**, minSdk 24 / targetSdk 36, `apksigner verify --print-certs` SHA-256 **`1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`** (고정 키 그대로 → 덮어쓰기 설치 가능)
  - AAB: `jarsigner -verify` 통과, 인증서 `CN=Saebit Consulting, OU=Saebit Viewer, O=Saebit Consulting, L=Seoul, ST=Seoul, C=KR`
- 산출물
  - `downloads/SaebitViewer-v2.1.0.apk` · 34,494,949 bytes · SHA-256 `d67c48bfc4d5c0b0e9e1dae887463a52b602b05601ff1bfa21fb413e41ae90c5` (ABI: arm64-v8a, armeabi-v7a)
  - `work/play-store-assets/SaebitViewer-v2.1.0-vc17-com.saebit.viewer-play-signed.aab` · 23,590,067 bytes · SHA-256 `c9569b3b1b8b8522cdf9565849a582b956eee7fbe49551bca72a7c9f1bc98786`
  - `work/play-store-assets/app-icon-512.png` (풀 로고로 새로 생성, 512×512)
  - `work/play-store-assets/screenshots/screenshot_01_home.png` · `screenshot_02_scan.png` · `screenshot_03_ocr.png` · `screenshot_04_document.png` (1080×1920, v2.1.0 UI)

## 참고
- ML Kit Text Recognition Korean은 Google ML Kit Terms of Service를 따릅니다. 모델이 앱에 포함된(bundled) 방식이라 첫 사용 때 별도 다운로드가 없고 오프라인에서도 동작합니다.
- 이 환경에는 폰·에뮬레이터가 없어 실제 카메라·ML Kit 인식은 단위 테스트와 코드 검증으로만 확인했습니다. 실기기에서 이상이 있으면 화면 캡처를 주시면 바로 고치겠습니다.


## Play Console 업데이트 (2026-12-20 00:09 KST)
- **스토어 등록정보**: 앱 아이콘 `app_icon_512_v210.png`(풀 로고 512×512)로 교체, 휴대전화 스크린샷 4장을 v2.1.0 화면(`screenshot_01_home_v210`, `02_scan_v210`, `03_ocr_v210`, `04_document_v210`)으로 교체. 새 스크린샷 4장은 이전과 같이 **AI 생성 애셋 라벨** 지정.
- **비공개 테스트 - Alpha**(trackId 4700880485932370254): `새 버전 만들기` → AAB `SaebitViewer-v2.1.0-vc17-com.saebit.viewer-play-signed.aab` 업로드 → 출시명 `v2.1.0 (17)`, 출시 노트 한국어(카메라 스캔 · 글자 추출→한글 · 풀 로고/UI) → 단계적 출시 100% → 저장.
  - 버전 검토: **오류 0 · 경고 3**(x86 ABI 제외로 기기 9대 지원 중단 — 휴대폰 2·태블릿 4·차량 3, 디버그 기호/가독화 파일 없음). 신규 설치 크기 19.2MB.
- **제출**: 게시 개요 → `검토를 위해 변경사항 3개 제출` → **제출 ID 2 · 2026-12-20 00:09 KST · 비공개 테스트 - Alpha, 스토어 등록정보 · 상태 "검토 중"**.
- 출시 트랙 상태: 활성 / 출시 버전 **v2.1.0 (17) 검토 중** / 국가·지역 1개(대한민국). (v2.0.0 (16)은 2026-12-19 23:46 게시 완료 — Google 검토 승인됨)
