새빛 뷰어 **v2.2.0** — 사진·스캔 글자 추출(OCR) → 한글(`.hwpx`) 결과에 **표는 편집 가능한 한글 표로, 그래프·도표·그림·도장은 원래 자리에 잘라 넣은 그림으로** 복원하는 버전입니다. 여전히 오프라인(폰 안에서만) 동작하며 서버 비용은 0원입니다.

## 무엇이 바뀌었나

### 1) 좌표 기반 표 인식 → 한글 표(`hp:tbl`)
- ML Kit 한국어 OCR의 `Text.Line` / `Text.Element` `boundingBox` 좌표만으로 표를 찾습니다 (`OcrTableDetector`).
  - **Y좌표가 겹치는 줄을 한 행(row)으로 묶습니다.** 표 한 줄이 칸마다 다른 OCR 줄로 돌아와도(같은 Y, 다른 X) 한 행으로 합쳐집니다.
  - 한 줄 안에서 단어 사이 간격이 글자 높이보다 넓으면 **칸**이 나뉜 것으로 봅니다.
  - 칸이 2개 이상인 행이 이어지면서 **칸의 왼쪽 X좌표가 다음 행에서도 반복**되면(허용 오차 ±글자 높이의 0.9배, 최소 14px) 표로 인정합니다. 열 2개 이상·행 2개 이상·적어도 두 열이 두 행 이상에서 같은 X에 놓여야 표로 봅니다 — 문단의 넓은 띄어쓰기는 표가 아닙니다.
  - 표 영역의 사각형(좌표)을 함께 돌려줘, 그래프·그림 검출에서 표 내부(격자선·칸 칠)를 그림으로 잘못 잡지 않게 뺍니다.
- 표는 표준 `.hwpx` 편집 가능 표(`hp:tbl` / `hp:tc`)로 만듭니다.
  - **열 너비는 종이에서 잰 실제 X좌표 간격**을 비율로 그대로 반영합니다(마지막 열은 쪽 너비에서 왼쪽 여백을 거울처럼 뺀 값). 글자 수 비례보다 실제 칸 너비에 가깝습니다.
  - 머리글 줄은 글자 높이가 다른 줄보다 크면 머리글로 판별해 어두운 바탕·흰 글자·가운데 정렬로 칠합니다.
- 일반 문단은 기존처럼 `hp:p`로, 문서 위→아래(Y좌표) 레이아웃 순서를 지켜 표·그림과 섞어 배치합니다.

### 2) 그래프·그림·도장 영역 검출 → 크롭 이미지 `.hwpx` 삽입(`hp:pic`)
- OCR에 쓴 쪽 이미지(ARGB 픽셀)에서 **OCR 글자 상자·표 영역 바깥에 있는 비백색 시각 영역**을 찾습니다 (`OcrFigureDetector`).
  - 종이 밝기를 픽셀 분포(70% 지점)로 추정해 글씨·선·색칠을 '잉크' 픽셀로 봅니다(빨간 도장·파란 그래프 같은 색도 포함).
  - 일정 크기 격자 칸(쪽 짧은 변/200, 최소 4px)으로 나눠 잉크 칸을 8방향 연결 조각으로 묶고, 가까운 조각은 합칩니다(그래프 막대·축·꺾은선처럼 조금 떨어진 부분을 한 그림으로).
  - 너무 작거나(짧은 변의 4%·2% 미만, 최소 48×36px) 잉크 밀도가 너무 낮은 것(2% 미만)·너무 큰 것(쪽 면적의 72% 초과 — 배경 사진·그림자)은 거릅니다. 작은 점 노이즈, 가는 구분선은 제외됩니다.
  - **표 격자선·서식 틀처럼 OCR 글자 줄 4개 넘게 감싸는 영역**은 그림이 아니라 표/틀로 보고 거릅니다.
  - 그래프 안에 들어간 글자(그래프 제목·축 라벨 등)는 그림과 함께 통째로 들어가므로 문단으로 중복해 넣지 않고, 편집 상자 평문에서도 뺍니다.
- 검출한 영역은 여유(6px)를 두고 크롭해 **PNG로 인코딩**합니다 (`PngEncoder` — 순수 Kotlin/Deflater, 8비트 RGBA).
- `HwpxWriter`가 크롭 이미지를 `.hwpx` ZIP 안 `BinData/imageN.png`에 넣고 `Contents/content.hpf` manifest에 `<opf:item id="imageN" href="BinData/imageN.png" media-type="image/png" isEmbeded="1"/>`를 추가하며, `Contents/section0.xml`의 원래 Y위치 자리에 `hp:pic`(`hc:img binaryItemIDRef="imageN"`)을 넣습니다. 크기는 본문 폭 대비 원래 그림 너비 비율(15~100%)로, 쪽 높이를 넘으면 줄입니다.
- **왕복 검증**: `HwpxWriter`가 만든 본문+표+그림 `.hwpx`를 기존 `HwpxParser`로 다시 읽어 글자·표(`<table>`)·그림(`<img class="pic" src="data:image/png;base64,…">`)이 그대로 파싱·표시되는지 테스트합니다.

### 3) OCR 결과 화면 정리
- 쪽마다 **`N쪽 · 문단 N · 표 N · 그림 N`** 요약을, 위 상태줄에 **`전체 N쪽 · 문단 N · 표 N · 그림 N · N자`** 요약을 보여 줍니다.
- `한글(.hwpx)로 만들기` 결과 창에 파일 이름·크기·쪽 수와 함께 **문단·표·그림 개수**를 보여 주고, 버튼을 **`새빛 뷰어로 열기` / `공유` / `폰에 저장`**으로 정리해 저장 직후 바로 앱 뷰어로 열 수 있습니다.
- 편집 상자에서 글자를 고친 쪽도 **그림은 그대로 유지**합니다. 줄 수가 그대로면 원래 Y위치에 끼워 넣고, 줄을 지우거나 더해 위치를 맞출 수 없으면 글자 문단 뒤에 순서대로 붙입니다.
- v2.1.0의 풀 로고(`SAEBIT CONSULTING`), UI 리뉴얼, 카메라 연속 스캔→PDF는 그대로 유지합니다.

## 확인한 것

- 단위 테스트 **227개 전부 통과** (`./gradlew testDebugUnitTest`) — 기존 219개 + 신규 `V22OcrTableFigureTest` 8개
  - `V22OcrTableFigureTest`:
    - 합성 '문서 사진' 픽스처(`ocr-page-fixture.png` — 제목·본문·3열 4행 표(격자선)·막대+꺾은선 그래프·가는 구분선·빨간 도장·점 노이즈·꼬리말)와 OCR 좌표(`ocr-page-fixture.lines.txt`)로 **그래프·도장 2개 검출 → 크롭 PNG → 표 1개·그림 2개 문서 → HWPX 생성(ZIP `BinData/image1.png`·`image2.png`, manifest, section `hp:tbl`·`hc:img` 순서) → `HwpxParser` 왕복(표·data URI 그림·문단)**
    - ML Kit가 표 한 줄을 칸마다 다른 줄로 돌려준 경우(같은 Y, 다른 X) 행 묶음·열 정렬·열 너비
    - 넓은 띄어쓰기만 있고 열 정렬이 반복되지 않는 줄은 표가 아님
    - 그래프·도장 검출, 글자·가는 구분선·점 노이즈 제외, 크롭 픽셀
    - `PngEncoder` PNG 규격·픽셀 일치
    - 편집한 쪽에서 그림 위치 유지 / 줄 수가 바뀌면 뒤에 붙임
    - 앱 배선(요약·바로 열기·문자열)
  - 픽스처 생성 스크립트: `tools/test-fixtures/generate_ocr_fixture.py`
- 빌드
  - `assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (고정 키 `fixed`)
  - `bundleRelease -PplayUpload` → Play 업로드용 AAB (키 `CN=Saebit Consulting`, 볼트 `SAEBIT_PLAY_UPLOAD_KEYSTORE`)
- 서명·버전
  - APK: `aapt2 dump badging` → `com.saebit.viewer` **versionCode 18 / versionName 2.2.0**, minSdk 24 / targetSdk 36, `apksigner verify --print-certs` SHA-256 **`1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`** (고정 키 그대로 → 덮어쓰기 설치 가능)
  - AAB: `jarsigner -verify` → `jar verified`, 인증서 `CN=Saebit Consulting, OU=Saebit Viewer, O=Saebit Consulting, L=Seoul, ST=Seoul, C=KR`
- 산출물
  - `downloads/SaebitViewer-v2.2.0.apk` · 34,528,729 bytes · SHA-256 `67b9f4bd39ecb71bfd70780ea6b225285d49229b4f9707e15ea050d2ed761104` (ABI: arm64-v8a, armeabi-v7a)
  - `work/play-store-assets/SaebitViewer-v2.2.0-vc18-com.saebit.viewer-play-signed.aab` · 23,615,121 bytes · SHA-256 `b902d09660a357da05e826f7d63ad215607f6289ebe9997b44e5d64237c44d8e`

## 참고
- 서버 API 없이 안드로이드 폰 오프라인(ML Kit Korean bundled + 순수 Kotlin 좌표 분석)에서만 동작합니다.
- 이 환경에는 폰·에뮬레이터가 없어 실제 카메라·ML Kit 인식 품질과 화면 렌더링은 단위 테스트·빌드로만 검증했습니다. 실기기에서 이상이 있으면 화면 캡처를 주시면 바로 고치겠습니다.
- 복잡한 표(셀 병합·여러 줄 칸·기울어진 사진)는 단순 좌표 규칙의 한계로 틀어질 수 있습니다(사용자 선택: "오프라인 유지 · 좌표 기반 단순 표 + 그래프 영역 이미지 삽입").

## Play Console 제출 (2026-12-20 06:50 KST)
- **비공개 테스트 - Alpha**(trackId 4700880485932370254): `새 버전 만들기` → AAB `SaebitViewer-v2.2.0-vc18-com.saebit.viewer-play-signed.aab` 업로드 → 출시명 `v2.2.0 (18)`, 출시 노트 한국어(표→한글 표·그래프/그림/도장 그림 삽입·문단/표/그림 개수 요약·바로 열기) → 단계적 출시 100% → 저장.
  - 버전 검토: **오류 0 · 경고 2개**(가독화 파일 없음, 네이티브 디버그 기호 없음 — 둘 다 비차단). 신규 설치 크기 19.3MB(이전 19.2MB 대비 +30.3KB), 업데이트 크기 2.54MB. ABI 2개(arm64-v8a, armeabi-v7a), 지원 기기 변동 없음(휴대폰 12,704·태블릿 6,987 등).
- **제출**: 게시 개요 → `검토를 위해 변경사항 1개 제출` → **제출 ID 3 · 2026-12-20 06:50 KST · 비공개 테스트 - Alpha · 상태 "검토 중"**.
- 트랙 상태: 활성 / 최신 **v2.2.0 (18) 검토 중** / 이전 **v2.1.0 (17) 게시 완료(2026-12-20 00:37 KST, 테스터에게 제공 중)**. (v2.1.0 제출 ID 2는 "출시됨" 확인)
