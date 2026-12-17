# 새빛 뷰어 (MomDocViewer)

PDF와 한글(HWP·HWPX) 문서를 **큰 글씨·고대비**로 보고, **손가락으로 확대**하며, 문서 안의 **링크를 바로 눌러** 열 수 있게 만든 Android 앱입니다. 폰에 설치되는 앱 이름은 **새빛 뷰어**입니다.

- 언어: Kotlin · Gradle (Kotlin DSL)
- 최소 지원: Android 7.0 (API 24) / 타깃: Android 14 (API 34)
- 패키지: `com.salimgear.momdocviewer` · 앱 표시 이름: **새빛 뷰어**
- 현재 버전: **v1.5** (versionCode 6)

## 내려받기 (폰에 설치)

- 최신 APK: [SaebitViewer-v1.5.apk](https://github.com/ventus0607/Pickle/releases/download/v1.5/SaebitViewer-v1.5.apk)
- 릴리스 페이지: https://github.com/ventus0607/Pickle/releases
- 요구 사항: Android 7.0 (API 24) 이상 · 처음 설치할 때만 "출처를 알 수 없는 앱 설치 허용" 필요
- v1.5은 v1.0~v1.4와 **같은 서명 키**로 빌드되어, 기존에 설치된 폰에 덮어쓰기 업데이트할 수 있습니다.

> 폰에서 위 링크를 열어 내려받은 뒤 파일을 누르면 설치됩니다. 설치 버튼이 반응하지 않으면 삼성 **자동 차단(Auto Blocker)** 이 켜져 있는지 확인하고, 설정 > 보안 및 개인정보 보호에서 잠시 꺼 주세요.

## 주요 기능

| 기능 | 설명 |
|---|---|
| 파일 열기 | `ACTION_OPEN_DOCUMENT`로 `.pdf`, `.hwp`, `.hwpx` 선택. 다른 앱에서 공유(`ACTION_SEND`)·열기(`ACTION_VIEW`)도 지원 |
| 카톡·문자 첨부파일 | 카카오톡·삼성 메시지 등의 `content://`/`file://` 첨부파일을 열 때 **앱 선택 목록에 뜸**. 확장자가 숨겨진 URI도 ContentResolver 표시 이름 + 매직 바이트(`%PDF`, ZIP `PK`, OLE2 `D0 CF 11 E0`)로 PDF/HWP/HWPX를 구분 |
| 최근에 본 문서 (v1.5) | 첫 화면(버튼 아래)에 최근 연 문서를 **최신순 최대 20개** 목록으로 표시. 파일 종류 뱃지(`PDF`/`HWP`/`HWPX`), 파일명, 열어본 시각(`오늘 17:30`, `어제 09:05`, `12월 17일`), 파일 크기. 항목을 누르면 바로 열기, ✕ 또는 길게 누르면 확인 후 목록에서 삭제 |
| 카톡 문서도 다시 열기 (v1.5) | 문서를 열 때 앱 내부 `filesDir/recent_docs/docs/`에 사본을 보관(최근 20개 초과 자동 정리)하고 `takePersistableUriPermission`도 시도해, 카톡·문자의 임시 `content://` 권한이 만료된 뒤에도 목록에서 **무조건 다시 열림** |
| 즐겨찾기 ⭐ (v1.5) | 최근 목록 각 항목의 ☆/★를 누르면 즐겨찾기로 **맨 위에 고정**. 다시 열어도 ⭐ 상태 유지, ⭐ 항목이 우선 정렬 |
| 문서 내 검색 🔍 (v1.5) | 보기 화면 도구줄의 `🔍 검색` → 찾을 글자 입력 후 **이전/다음** 이동. HWP/HWPX는 WebView `findAllAsync`/`findNext`로 하이라이트, PDF는 PDFBox로 페이지별 글자를 추출해 해당 쪽으로 자동 이동·쪽 표시 |
| 공유 📤 (v1.5) | `FileProvider`로 현재 문서의 사본을 `ACTION_SEND` 공유 시트에 넘겨 **카카오톡·문자 등으로 바로 전달**(원래 파일 이름 그대로) |
| 인쇄 🖨 (v1.5) | Android `PrintManager`로 HWP/HWPX(WebView)와 PDF를 바로 인쇄하거나 **PDF로 저장** |
| PDF 뷰어 | Android 기본 `PdfRenderer`로 페이지를 고해상도로 렌더링. **두 손가락 핀치 줌(1~5배)과 손가락 드래그 이동**, 또는 화면 아래 **더 크게/작게** 버튼 |
| PDF 링크 | PDFBox-Android로 페이지별 링크 주석(URI)과 본문 속 URL을 추출해, 각 페이지 아래에 **큰 파란 링크 버튼**으로 표시(줌 상태에서도 누를 수 있음) |
| HWP 뷰어 | 옛날 한글 바이너리 `.hwp`(한글 5.0 OLE2)를 hwplib으로 읽어 **A4 용지 모양**의 흰 종이 카드(회색 바탕 위)로 표시. 문단 정렬·글자 크기/굵기/기울임/색/밑줄/취소선, 표의 병합·열 너비·셀 배경색·테두리, **본문 이미지(BinData)**까지 문서 서식 그대로 렌더링 |
| HWPX 뷰어 | `.hwpx`(ZIP) 안의 `header.xml`(charPr·paraPr·borderFill)과 `section*.xml`을 파싱해 같은 A4 카드로 렌더링. 표 병합·열 너비·셀 배경색·테두리, **BinData 이미지**, 글자/문단 서식 반영 |
| 링크 (HWP/HWPX) | 상단 별도 링크 박스 없이 **문서 원문 위치 그대로** 파란색 밑줄 링크(`www.…`는 `https://`로 연결). 누르면 기본 브라우저로 열림 |
| A4 맞춤 화면 | 처음 열면 A4 가로 전체가 화면 폭에 딱 맞게 축소되어 한눈에 보임(약 42~47%). 두 손가락 핀치 확대/축소, 더블탭, ‘더 크게/작게’ 버튼 모두 동작 |
| 미지원 안내 | 열기 암호가 걸린 `.hwp`, 한글 2.0~3.0 아주 오래된 `.hwp`는 이유를 큰 글씨로 안내 |
| 큰 글씨 UI | 버튼 높이 56~96dp, 글씨 17~34sp, 흰 배경 + 진한 남색/검정 고대비. 첫 화면은 [로고 + 제목] → [열기 버튼 3개] → [최근 본 문서 목록]만 깔끔하게 배치(안내 카드 없음). 버튼 글씨는 좁은 화면에서도 한 줄로 자동 맞춤 |
| 브랜드 | 런처 아이콘(적응형·원형·구형 모두)은 원본 **전체 로고**(심볼 + `SAEBIT CONSULTING` 글자)를 안전영역 안에 배치. 첫 화면은 로고를 왼쪽에 두고 오른쪽에 **‘새빛 문서 뷰어’ 한 줄** 제목 |

## 폴더 구조

```
MomDocViewer/
├─ .github/workflows/build-apk.yml   # GitHub Actions: assembleDebug → app-debug.apk 아티팩트 업로드
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
└─ app/
   ├─ build.gradle.kts
   └─ src/
      ├─ main/
      │  ├─ AndroidManifest.xml       # DocumentActivity(VIEW/SEND) + FileProvider
      │  ├─ java/com/salimgear/momdocviewer/
      │  │  ├─ App.kt                 # PDFBox 리소스 초기화
      │  │  ├─ MainActivity.kt        # 홈 화면(열기 버튼, 최근 목록·⭐·✕)
      │  │  ├─ DocumentActivity.kt    # PDF/HWP/HWPX 표시·확대·링크·검색·공유·인쇄
      │  │  ├─ RecentDocsStore.kt     # 최근 문서 저장(최대 20, 중복 제거, ⭐ 고정, 내부 사본 관리)
      │  │  ├─ RecentFormat.kt        # 최근 목록 시각("오늘 17:30")·크기 표기
      │  │  ├─ PdfSearch.kt           # PDF 페이지별 글자 추출(PDFBox) + 페이지 검색
      │  │  ├─ ZoomablePdfLayout.kt   # PDF 핀치 줌 + 드래그 + 쪽 이동 컨테이너
      │  │  ├─ PdfLinkExtractor.kt    # PDF 링크 주석 + URL 텍스트 추출
      │  │  ├─ DocHtml.kt             # HWP/HWPX 공용 A4 HTML/CSS 생성(서식·링크·이미지)
      │  │  ├─ HwpxParser.kt          # HWPX → HTML 변환
      │  │  ├─ HwpParser.kt           # HWP 5.0(.hwp) → HTML 변환 (hwplib)
      │  │  └─ FileTypeDetector.kt    # PDF/HWP/HWPX/구형 HWP 판별 (매직 바이트 + ContentResolver)
      │  ├─ java/javax/xml/bind/DatatypeConverter.java  # Android에 없는 javax.xml.bind 최소 스텁(hwplib 링크용)
      │  └─ res/
      │     ├─ layout/ activity_main.xml, activity_document.xml, item_recent.xml
      │     ├─ xml/file_paths.xml     # FileProvider가 공유용 폴더(share_out)만 노출
      │     └─ drawable/… values/…    # 배경·뱃지 드로어블, 색/문자열/테마
      └─ test/
         ├─ java/com/salimgear/momdocviewer/HwpParserTest.kt
         ├─ java/com/salimgear/momdocviewer/HwpxParserTest.kt
         ├─ java/com/salimgear/momdocviewer/DocHtmlTest.kt
         ├─ java/com/salimgear/momdocviewer/RecentDocsStoreTest.kt   # 저장/정렬/중복/최대 20/⭐/사본 유지
         ├─ java/com/salimgear/momdocviewer/RecentFormatTest.kt      # 오늘·어제·날짜·크기 표기
         ├─ java/com/salimgear/momdocviewer/PdfSearchTest.kt         # PDF 페이지 검색
         ├─ resources/sample-table-hyperlink.hwp   # 테스트용 합성 HWP 샘플(하이퍼링크·표 포함)
         └─ resources/sample-format.hwpx           # 테스트용 합성 HWPX 샘플(서식·표 병합·이미지·링크)
```

## 빌드 방법

### 1) GitHub Actions로 자동 빌드 (권장)

이 폴더를 GitHub 저장소에 올리면 `.github/workflows/build-apk.yml`이 자동으로 실행됩니다.

- 트리거: `main`(또는 `master`) 브랜치에 푸시, Pull Request, 수동 실행(`workflow_dispatch`)
- 결과: Actions 실행 화면의 **Artifacts → `mom-doc-viewer-debug-apk`** 에서 `app-debug.apk` 다운로드

### 2) Android Studio에서 직접 빌드

1. Android Studio에서 이 폴더를 엽니다. (Gradle 동기화 시 JDK 17 필요)
2. 메뉴 **Build → Build Bundle(s) / APK(s) → Build APK(s)**
3. `app/build/outputs/apk/debug/app-debug.apk` 생성

### 3) 명령줄에서 빌드

JDK 17과 Android SDK(플랫폼 34, 빌드 도구 34.0.0)가 설치된 상태에서:

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
# 결과: app/build/outputs/apk/debug/app-debug.apk

# 단위 테스트 (HWP/HWPX 파서 + 최근 문서 저장·검색 로직)
./gradlew testDebugUnitTest
# 실제 .hwp 파일로도 검증하려면:
MOMDOC_EXTERNAL_HWP=/path/to/real.hwp ./gradlew testDebugUnitTest --rerun-tasks
```

## 어머님께 설치·사용 안내

1. 받은 `SaebitViewer-v1.5.apk` 파일을 폰으로 보냅니다(카카오톡 ‘나에게 보내기’ 등).
2. 휴대폰에서 파일을 눌러 설치합니다. **“출처를 알 수 없는 앱 설치 허용”**을 한 번 켜야 할 수 있습니다.
   - 예전 버전이 이미 설치돼 있으면 그대로 덮어쓰면 됩니다.
3. 홈 화면의 **새빛 뷰어** 아이콘을 누르면 큰 버튼들이 보입니다.
   - 📄 **PDF 파일 열기**
   - 📝 **한글(HWP·HWPX) 파일 열기**
   - 📂 **다른 파일 열기**
4. 버튼 아래 **🕘 최근에 본 문서** 목록에 최근에 연 문서가 보입니다.
   - 누르면 바로 열립니다. **☆를 누르면 ⭐(맨 위 고정)**, **✕를 누르면 목록에서 지우기**(문서 원본은 지워지지 않음).
   - 카카오톡·문자로 받은 문서도 한 번 열어 두면 목록에 남아 나중에 다시 열 수 있습니다.
5. 문서를 연 뒤 화면 아래 도구줄에서
   - **🔍 검색**: 찾을 글자를 넣고 `다음 ▶` / `◀ 이전`으로 결과를 넘겨 봅니다.
   - **📤 공유**: 카카오톡·문자로 문서를 바로 보냅니다.
   - **🖨 인쇄**: 인쇄하거나 **PDF로 저장**합니다.
6. **두 손가락으로 벌리면** 문서가 커지고, 손가락으로 끌어서 옮길 수 있습니다. 화면 아래 **🔍 더 크게 / 작게** 버튼으로 글씨를 키울 수도 있습니다.

> 참고: 열기 암호가 걸린 `.hwp`와 한글 2.0~3.0 시절의 아주 오래된 `.hwp`는 열 수 없고, 그 이유를 화면에 안내합니다. 한글에서 암호를 풀거나 ‘다른 이름으로 저장 → HWP/HWPX/PDF’로 저장하면 열립니다.

## 라이선스 메모

- 링크·텍스트 추출: [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache License 2.0)
- HWP 5.0 파싱: [hwplib](https://github.com/neolord0/hwplib) (Apache License 2.0, 내부에 리패키지된 Apache POI 포함)
- UI: AndroidX / Material Components (Apache License 2.0)
