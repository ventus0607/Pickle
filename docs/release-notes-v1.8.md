새빛 뷰어 **v1.8** — 사진을 고를 때 **체크하기 전에 돋보기로 먼저 크게 확인**할 수 있는 **앱 안 사진 선택 화면**과, 앱 전체를 더 또렷하고 현대적으로 바꾼 **Pretendard 글꼴**을 담은 버전입니다.

## 이번 버전에서 바뀐 것

### 1. 앱 안 사진 선택 화면 — 사진마다 **체크 전에** 돋보기로 크게 보기
- 첫 화면의 **사진 여러 장 → PDF 하나로**를 누르면, 휴대폰 기본 사진 선택기 대신 **새빛 뷰어 안의 사진 고르기 화면**이 열립니다.
  - 휴대폰에 저장된 사진을 **최신순**으로 3열 격자로 보여 줍니다 (`MediaStore.Images`).
  - **사진마다 왼쪽 위**: **선택 체크박스**(흰 원 위 네모) + 고른 순서대로 붙는 **번호 뱃지(1, 2, 3…)**.
  - **사진마다 오른쪽 위**: **흰색 원형 돋보기 버튼**. **체크하기 전에** 눌러 그 사진을 **전체 화면**으로 열 수 있습니다.
    - 두 손가락으로 벌려 **최대 6배** 확대, 끌어서 이동, 두 번 눌러 2.5배/원래대로
    - 위쪽에 `사진 N · 두 손가락으로 벌려 크게 보세요` 안내, 아래 **닫기** 버튼, 보는 동안 화면 꺼짐 방지
    - 돋보기를 눌러도 체크 상태는 바뀌지 않습니다 — 서류 글씨를 먼저 읽어 보고 고를 수 있어요.
  - **아래쪽**: 고른 사진이 순서대로 쌓이는 **미리보기 띠**(번호 + 작은 사진 + ✕로 빼기)와 큰 **`다음 (N장) · 순서/회전`** 버튼.
    - 버튼을 누르면 바로 기존 **사진 순서 · 회전** 화면으로 이어집니다(거기서도 사진마다 돋보기 · 위로/아래로 · 90° 회전 · 빼기 그대로).
  - 한 번에 **최대 60장**까지 고를 수 있습니다.
- **권한 안내**: 처음 열 때 사진 접근 권한을 요청합니다 — Android 13(API 33) 이상은 `READ_MEDIA_IMAGES`, Android 7~12(API 24–32)는 `READ_EXTERNAL_STORAGE`.
  - 허용하지 않아도 화면 아래 **`기본 사진 선택기로 열기`** 버튼으로 휴대폰 기본 사진 선택기를 이용할 수 있습니다.
  - 사진이 없거나 읽지 못할 때도 같은 안내와 기본 선택기 버튼이 나옵니다.

### 2. 앱 전체 글꼴 **Pretendard** (SIL Open Font License 1.1)
- 무료 상용 안전 한글 글꼴 **Pretendard v1.3.9**(Regular·Medium·Bold)를 앱에 넣었습니다.
  - `app/src/main/res/font/pretendard_regular.ttf` · `pretendard_medium.ttf` · `pretendard_bold.ttf` (진짜 TrueType 파일, 2.6~2.7MB씩)
  - 라이선스 전문은 `app/src/main/assets/fonts/Pretendard-OFL.txt`로 APK에 함께 들어 있습니다.
- `Theme.MomDocViewer`의 `android:fontFamily` / `fontFamily`를 Pretendard로 바꿔 **첫 화면 · 문서 화면 · 사진 선택 · 사진 순서·회전 · 대화상자** 전체에 적용했습니다.
- Material 기본 글자 모양(버튼·제목·본문 등)에 박혀 있던 `sans-serif`도 Pretendard로 바꾼 스타일(`TextAppearance.MomDocViewer.*`)로 덮어써서, **버튼 글씨까지 모두 Pretendard**로 보입니다.
- 프로그램으로 만든 글자(`PhotoZoomDialog`, `PhotoOrderActivity`, `PhotoPickerActivity`, `DocumentActivity` 일부)도 `AppFonts` 도우미로 Pretendard Regular/Medium/Bold를 직접 지정해, 오래된 Android 7~8 기기에서도 같은 글꼴로 보입니다.

### 버전 정보
- 버전 **1.8** (versionCode 13) · 패키지 `com.salimgear.momdocviewer`
- 요구 사항: Android 7.0 (API 24) 이상 · 타깃 Android 14 (API 34)
- 서명: 고정 키 `keystore/saebit-viewer.jks` (SHA-256 `1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`) → v1.7.3이 설치돼 있으면 지우지 않고 덮어쓰기 업데이트
- 빌드 검증: `./gradlew clean assembleDebug testDebugUnitTest` 통과 (단위 테스트 150개, 실패 0)
- 크기 19,568,486 바이트 · SHA-256 `c1518c13cd3ec88bea355af676a779188f0bce859ed0b50773b533a7486cbf8f`
  (Pretendard 글꼴 3종 약 8MB가 더해져 이전 16.0MB에서 19.6MB로 커졌습니다)

## 확인한 것 · 확인하지 못한 것
- **자동 테스트(150개 통과)**: 새로 14개를 더했습니다.
  - `PhotoSelectionStateTest` (6): 누른 순서대로 번호(1, 2, 3…) 붙기, 체크 해제 시 뒤 번호 당겨짐, 최대 장수 초과 거부·자리 나면 추가, 지운 뒤 다시 고르면 맨 뒤로, 화면 재생성 시 선택 순서 복원(중복 제거·최대 장수), 지우기.
  - `PhotoPickerModelsTest` (5): 최신순 정렬(DATE_ADDED 내림차순), 같은 시각이면 id 큰 것 먼저, 입력 목록 유지, API 24~32는 `READ_EXTERNAL_STORAGE` / API 33+는 `READ_MEDIA_IMAGES`.
  - `PretendardFontTest` (3): 세 TTF가 HTML이 아닌 진짜 TrueType 헤더(`00 01 00 00`)와 `Pretendard` 이름표를 가진 1MB 이상 파일인지, 글꼴 패밀리·테마(`android:fontFamily`·`fontFamily`·`textAppearanceButton` 등)가 Pretendard를 가리키는지, OFL 라이선스가 APK 자산에 들어 있는지.
  - 기존 136개도 그대로 통과.
- **APK에서 확인한 것**: versionCode 13 / versionName 1.8, `READ_MEDIA_IMAGES`와 `READ_EXTERNAL_STORAGE(maxSdkVersion=32)` 권한, `PhotoPickerActivity` 등록, `res/font/pretendard*.ttf` 3개와 `res/font/pretendard.xml`·`assets/fonts/Pretendard-OFL.txt` 포함, 테마 `android:fontFamily=@font/pretendard`·`textAppearanceButton=@style/TextAppearance.MomDocViewer.Button`(→ `@font/pretendard`), 고정 키 서명, `zipalign` 통과.
- **기기에서 직접 확인하지 못한 부분**: 이 환경에는 폰/에뮬레이터가 없어 **터치 동작과 실제 화면은 계측 테스트로 확인하지 못했습니다** — ① 권한 요청 창과 허용/거부 후 격자·안내 화면 전환, ② 격자 카드의 체크박스·번호 뱃지·돋보기 버튼 위치와 눌림, ③ 체크 전 돋보기 전체 화면 확대·닫기, ④ 아래 미리보기 띠와 `다음 (N장) · 순서/회전` → 순서·회전 화면 → PDF 생성 흐름, ⑤ Pretendard가 모든 화면에서 실제로 그려지는 모습. 빌드·리소스·서명·JVM 단위 테스트로 검증한 상태이니 실제 폰에서 한 번 봐 주시면 좋겠습니다.

## 설치 방법
1. 받은 `SaebitViewer-v1.8.apk` 파일을 폰으로 보냅니다(카카오톡 ‘나에게 보내기’ 등).
2. 파일을 눌러 설치합니다. v1.7.3이 이미 설치돼 있으면 지우지 않고 그대로 덮어쓰면 됩니다(같은 서명 키).
3. 처음 설치라면 “출처를 알 수 없는 앱 설치”를 한 번 허용해야 합니다.
4. 처음으로 **사진 여러 장 → PDF 하나로**를 눌렀을 때 나오는 “사진 접근 권한 허용”을 눌러 주세요. 허용하지 않아도 화면의 **`기본 사진 선택기로 열기`**로 사진을 고를 수 있습니다.
