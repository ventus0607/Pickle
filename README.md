# 어머님 문서 보기 (MomDocViewer)

어머님이 PDF와 한글(HWPX) 문서를 **큰 글씨·고대비**로 보고, 문서 안의 **링크를 바로 눌러** 열 수 있게 만든 Android 앱입니다.

- 언어: Kotlin · Gradle (Kotlin DSL)
- 최소 지원: Android 7.0 (API 24) / 타깃: Android 14 (API 34)
- 패키지: `com.salimgear.momdocviewer`

## 내려받기 (폰에 설치)

- 최신 APK: [MomDocViewer-debug.apk (v1.0)](https://github.com/ventus0607/Pickle/releases/download/v1.0/MomDocViewer-debug.apk)
- 릴리스 페이지: https://github.com/ventus0607/Pickle/releases
- 요구 사항: Android 7.0 (API 24) 이상 · 처음 설치할 때만 "출처를 알 수 없는 앱 설치 허용" 필요

> 폰에서 위 링크를 열어 내려받은 뒤 파일을 누르면 설치됩니다. 설치 버튼이 반응하지 않으면 삼성 **자동 차단(Auto Blocker)** 이 켜져 있는지 확인하고, 설정 > 보안 및 개인정보 보호에서 잠시 꺼 주세요.

## 주요 기능

| 기능 | 설명 |
|---|---|
| 파일 열기 | `ACTION_OPEN_DOCUMENT`로 `.pdf`, `.hwpx` 선택. 다른 앱에서 공유(`ACTION_SEND`)·열기(`ACTION_VIEW`)도 지원 |
| 최근 문서 | 마지막으로 본 문서를 홈 화면에서 한 번에 다시 열기 |
| PDF 뷰어 | Android 기본 `PdfRenderer`로 페이지를 고해상도로 렌더링. **더 크게/작게** 버튼으로 0.8배~2.5배 확대(가로 스크롤 지원) |
| PDF 링크 | PDFBox-Android로 페이지별 링크 주석(URI)과 본문 속 URL을 추출해, 각 페이지 아래에 **큰 파란 링크 버튼**으로 표시 |
| HWPX 뷰어 | `.hwpx`(ZIP) 안의 `Contents/section*.xml`을 파싱해 문단·표·하이퍼링크를 큰 글씨 HTML로 렌더링(WebView). 문서 상단에 **링크 바로가기 버튼 모음** + 본문 인라인 링크 모두 탭 가능. ‘더 크게/작게’로 글씨 크기 100%~250% 조절. (문서에 삽입된 사진·그림은 표시하지 않고 글·표·링크 중심으로 보여 줍니다.) |
| 구형 HWP | 예전 바이너리 `.hwp`는 열지 않고, HWPX/PDF로 저장해 다시 열라는 **큰 안내 문구** 표시 |
| 큰 글씨 UI | 버튼 높이 64~96dp, 글씨 17~38sp, 흰 배경 + 진한 남색/검정 고대비 |

## 폴더 구조

```
MomDocViewer/
├─ .github/workflows/build-apk.yml   # GitHub Actions: assembleDebug → app-debug.apk 아티팩트 업로드
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
└─ app/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/salimgear/momdocviewer/
      │  ├─ App.kt                 # PDFBox 리소스 초기화
      │  ├─ MainActivity.kt        # 홈 화면(열기 버튼, 최근 문서)
      │  ├─ DocumentActivity.kt    # PDF/HWPX 표시·확대·링크 열기
      │  ├─ PdfLinkExtractor.kt    # PDF 링크 주석 + URL 텍스트 추출
      │  ├─ HwpxParser.kt          # HWPX → 큰 글씨 HTML 변환
      │  └─ FileTypeDetector.kt    # PDF/HWPX/구형 HWP 판별
      └─ res/…                     # 레이아웃, 색/테마, 아이콘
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
gradle assembleDebug
# 결과: app/build/outputs/apk/debug/app-debug.apk
```

## 어머님께 설치·사용 안내

1. 받은 `app-debug.apk` 파일을 어머님 휴대폰으로 보냅니다(카카오톡 ‘나에게 보내기’ 등).
2. 휴대폰에서 파일을 눌러 설치합니다. **“출처를 알 수 없는 앱 설치 허용”**을 한 번 켜야 할 수 있습니다.
3. 홈 화면의 **어머님 문서 보기** 아이콘을 누르면 큰 버튼 두 개가 보입니다.
   - 📄 **PDF 파일 열기**
   - 📝 **한글(HWPX) 파일 열기**
4. 문서를 고르면 페이지가 크게 펼쳐지고, 페이지 아래(또는 문서 위쪽)에 **파란 링크 버튼**이 나옵니다. 누르면 기본 브라우저로 열립니다.
5. 글씨가 작으면 화면 아래 **🔍 더 크게**를 누르세요.

> 참고: 예전 한글 프로그램의 바이너리 `.hwp` 파일은 앱에서 직접 열 수 없습니다. 한글에서 `다른 이름으로 저장 → HWPX` 또는 `PDF로 저장` 후 열면 됩니다.

## 라이선스 메모

- 링크 주석 추출: [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache License 2.0)
- UI: AndroidX / Material Components (Apache License 2.0)
