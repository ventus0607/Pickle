새빛 뷰어 **v1.9.0** — 첫 화면에 **새빛컨설팅 한 줄 브랜드 바**와 **💬 카톡 상담** 버튼을 넣고, 누르면 열리는 **‘새빛컨설팅 업무 안내’** 바텀시트에서 상호·업무 범위·주요 업무·대표전화·카카오톡 상담을 바로 볼 수 있는 버전입니다.

## 무엇이 바뀌었나

### 1) 첫 화면: 한 줄 브랜드 바 + 작은 카톡 상담 버튼
- 로고(‘새빛 문서 뷰어’) 바로 아래에 **한 줄짜리 브랜드 바**를 넣었습니다. 문구는 **`전기·소방·통신·전문건설 면허 컨설팅`**.
- 바를 누르면 **새빛컨설팅 업무 안내** 바텀시트가 열립니다. (큰 설명 카드가 아니라 한 줄이라 문서 열기 버튼과 최근 목록 자리를 거의 차지하지 않습니다.)
- 바 오른쪽에 **노란색 `💬 카톡 상담` 작은 버튼**이 있어 한 번 누르면 바로 카카오톡 채널 채팅으로 연결됩니다.
- 지문 잠금 버튼·문서 열기 버튼 4개·최근 문서 목록은 그대로입니다.

### 2) ‘새빛컨설팅 업무 안내’ 바텀시트
누르면 아래 내용이 깔끔하게 정리된 시트가 아래에서 올라옵니다.

- **상호**: 새빛컨설팅 · **파트너**: 태양M&A
- **업무 안내**: 전기공사업 · 정보통신공사업 · 소방시설공사업 · 전문건설업 면허 컨설팅
- **주요 업무**: 신규등록 · 양도양수 · 분할합병 · 개인면허 법인전환 · 기업진단 서류 컨설팅 (설계·감리업 제외)
- **대표전화 `02-858-0775`** — 누르면 전화 앱의 **다이얼 화면**이 번호가 채워진 채로 열립니다 (`tel:028580775`, 바로 발신하지 않음 · `CALL_PHONE` 권한 없음)
- **`💬 카카오톡 상담 요청`** — 누르면 카카오톡 채널 채팅 `https://pf.kakao.com/_xgsHlX/chat` 이 열립니다
- 아래 **닫기** 버튼(또는 시트 바깥을 누르면 닫힘)

## 확인한 것

- `./gradlew --offline assembleRelease testDebugUnitTest -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease` — **BUILD SUCCESSFUL · 단위 테스트 180개 전부 통과** (v1.8.1의 172개 + v1.9.0에서 8개 추가)
  - `ConsultingInfoTest` (8): 대표전화 표시 번호와 `tel:` 주소 일치(`02-858-0775` ↔ `tel:028580775`), 카카오톡 채널 주소(`https://pf.kakao.com/_xgsHlX/chat`), 상호·파트너·업무 범위·주요 업무 문구가 `strings.xml`에 있는지, 첫 화면 헤더 아래·문서 열기 버튼 위에 브랜드 바(`brandBar`)와 카톡 버튼(`btnKakaoQuick`)이 있는지, 시트에 카톡 CTA·전화·닫기 항목이 있는지, 레이아웃이 참조하는 문자열·색·드로어블이 모두 정의돼 있는지, `MainActivity`가 `ACTION_DIAL`·`ACTION_VIEW`로 연결하는지, 매니페스트에 `CALL_PHONE` 권한이 없는지
  - (참고: 오프라인 빌드 환경에 린트 라이브러리가 캐시돼 있지 않아 `lintVitalRelease`만 제외하고 빌드했습니다. 이전 버전의 릴리스 빌드 방식과 동일합니다.)
- 서명: 고정 키 `keystore/saebit-viewer.jks` — `apksigner verify --print-certs` SHA-256 **`1da04dc39423c4bfca62dc2e9690cbd4a6a8206725a99267e27a00b876ccce2b`** (v1.6.1 이후와 동일 · 덮어쓰기 설치 가능)
- 버전/패키지: `aapt2 dump badging` → `com.salimgear.momdocviewer` **versionCode 15 / versionName 1.9.0**, minSdk 24 / targetSdk 34
- `zipalign -c 4` 통과, APK 안에 `view_consulting_sheet` 레이아웃·`consult_bar_text` 문자열·`bg_brand_bar` 드로어블·`kakao_yellow` 색이 들어갔는지 확인
- APK: `SaebitViewer-v1.9.0.apk` · 17,696,493 bytes (16.9MB) · SHA-256 `3353990c9897a49efa38d282a5ce53e7f90679eb2cbf9c880cb8bd5023f2231d`

### 버전 정보
- 버전 **1.9.0** (versionCode 15) · 패키지 `com.salimgear.momdocviewer`
- 요구 사항: Android 7.0 (API 24) 이상 · 타깃 Android 14 (API 34)
