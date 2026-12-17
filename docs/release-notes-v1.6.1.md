새빛 뷰어 **v1.6.1** — **설치(덮어쓰기 업데이트) 오류를 고친 버전**입니다. 기능은 v1.6과 같고, 앱 서명 키만 폰에 이미 설치된 앱과 같은 키로 다시 맞췄습니다.

## 무엇이 문제였나

v1.6을 설치할 때 안드로이드가 **"앱이 설치되지 않음"** 만 띄우고 설치를 거부했습니다. 원인은 앱 내용이 아니라 **서명 인증서**였습니다.

| 버전 | 서명 인증서 SHA-256 |
|---|---|
| v1.0 · v1.1 · v1.2 · v1.3 | `1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b` |
| v1.4 · v1.5 · v1.6 | `30e8ac24f0474850f6c60538d689f5f49435ff91b59d20bee6833d7d5f2d0832` |
| **v1.6.1 (이번 버전)** | `1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b` |

- 빌드 도구는 서명 키를 `~/.android/debug.keystore`에서 찾는데, v1.4를 빌드한 실행 환경의 홈 경로가 달라지면서 **새 debug.keystore가 만들어졌고**, 그때부터 서명이 바뀌었습니다.
- 안드로이드는 같은 패키지(`com.salimgear.momdocviewer`)를 **덮어쓰기 설치할 때 인증서가 이전과 다르면 무조건 거부**합니다(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). 화면에는 이유 없이 "앱이 설치되지 않음"만 표시됩니다.
- v1.4·v1.5·v1.6은 서로 서명이 같아서, v1.4가 설치되지 않은 폰에서는 계속 실패했습니다.

## 함께 점검해서 문제없음을 확인한 항목

- `aapt2 dump xmltree AndroidManifest.xml`: v1.6에서 추가한 `ACTION_VIEW` / `ACTION_SEND` 인텐트 필터, `android:exported`, `pathSuffix`, `mimeType`, FileProvider authority(`com.salimgear.momdocviewer.fileprovider`) 문법 이상 없음
- `apksigner verify`: APK Signature Scheme **v2 정상**(minSdk 24라 v1 서명은 필요 없음)
- `zipalign -c -v 4`: 정렬 통과(`resources.arsc` 포함)
- `versionCode` 6 → 7 상승, 패키지명 동일, `minSdkVersion 24` / `targetSdkVersion 34` 유지
- Release 자산과 로컬 빌드의 SHA-256 일치(내려받은 파일 손상 아님)

## 이번 버전에서 바뀐 것

1. 서명을 **폰에 설치된 v1.0~v1.3과 같은 키**로 되돌려 다시 서명했습니다 → 기존 앱을 **지우지 않고 덮어써서** 바로 업데이트됩니다.
2. 서명 키를 프로젝트 안 `keystore/saebit-viewer.jks`에 **고정 보관**하고, `app/build.gradle.kts`의 `signingConfigs`가 항상 이 키로 서명하도록 바꿨습니다. (키스토어는 `.gitignore`로 공개 저장소에 올라가지 않습니다)
3. `versionCode 8` / `versionName "1.6.1"`로 올려 이전 버전 위에 정상 업데이트되게 했습니다.
4. README의 "v1.6은 v1.0~v1.5와 같은 서명 키"라는 잘못된 안내를 바로잡았습니다.

## 설치 방법

1. 아래 Assets의 **SaebitViewer-v1.6.1.apk** 를 폰에서 내려받습니다.
2. 내려받은 파일을 눌러 설치합니다. "출처를 알 수 없는 앱 설치 허용"을 한 번 켜야 할 수 있습니다.
3. 예전 버전이 설치돼 있으면 **지우지 않고 그대로 덮어쓰면** v1.6.1로 업데이트됩니다.

### 만약 그래도 "앱이 설치되지 않음"이 뜨면

이미 v1.4 · v1.5 · v1.6 중 하나가 폰에 설치된 경우(그 키로 서명된 앱)에는 한 번만 지우고 설치해야 합니다.

1. 설정 → 애플리케이션 → **새빛 뷰어** → **삭제**
2. `SaebitViewer-v1.6.1.apk` 다시 설치
3. 이후로는 서명 키가 고정되어 **삭제 없이 계속 업데이트**됩니다.
   (최근 본 문서 목록·즐겨찾기·메모는 앱 내부 저장소에 있어 삭제 시 함께 지워집니다. 원본 문서는 지워지지 않습니다.)

## 이 버전 정보

- 버전 1.6.1 (versionCode 8) · 패키지 `com.salimgear.momdocviewer`
- 요구 사항: Android 7.0 (API 24) 이상 · 타깃 Android 14 (API 34)
- 서명: 고정 키 `keystore/saebit-viewer.jks` (v1.0~v1.3과 동일, SHA-256 `1da04d…ce2b`)
- 빌드 검증: `./gradlew clean assembleDebug testDebugUnitTest` 통과 (단위 테스트 80개, 실패 0)
- 크기 15,852,581 바이트 · SHA-256 `568745af096ce0aec1abc51c6a4899d0f8afa07a76786258a45c5971130ff775`
