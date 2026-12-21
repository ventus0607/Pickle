# 새빛 뷰어 (MomDocViewer)

카톡·메일로 받은 **PDF · 한글(HWP·HWPX) · 엑셀(XLSX·XLS·CSV) · 워드(DOCX) · 텍스트(TXT) · ZIP 압축파일**을 폰에서 바로 열어 보고, **펜으로 체크·밑줄**을 긋고, **글자를 꾹 눌러 선택해 복사**하고, **PDF로 바꿔 저장·공유**하는 Android 앱입니다. 폰에 설치되는 앱 이름은 **새빛 뷰어**입니다.

- 언어: Kotlin · Gradle (Kotlin DSL)
- 최소 지원: Android 7.0 (API 24) / 타깃: Android 16 (API 36)
- 패키지: `com.saebit.viewer` · 앱 표시 이름: **새빛 뷰어**
- 현재 버전: **v2.3.0** (versionCode 20) — 무료 문서 뷰어 + **새빛 뷰어 Pro**(Google Play Billing v8 (`billing:8.0.0`), `saebit_pro_lifetime` ₩19,000 · `saebit_pro_monthly` ₩3,900/월)

## 내려받기 (폰에 설치)

- 최신 APK: [SaebitViewer-v2.3.0.apk](https://github.com/ventus0607/Pickle/releases/download/v2.3.0/SaebitViewer-v2.3.0.apk)
- 릴리스 페이지: https://github.com/ventus0607/Pickle/releases
- 요구 사항: Android 7.0 (API 24) 이상 · 처음 설치할 때만 "출처를 알 수 없는 앱 설치 허용" 필요
- v2.3.0은 v2.2.1 이하와 **같은 고정 서명 키**(`keystore/saebit-viewer.jks`)로 빌드되어, 이미 설치돼 있으면 지우지 않고 덮어쓰기 업데이트됩니다. (패키지 이름은 v2.0.0부터 `com.saebit.viewer`)
  (v1.4~v1.6은 빌드 환경이 바뀌며 서명 키가 달라져 설치가 거부되었습니다. 자세한 원인과 조치는 [docs/release-notes-v1.6.1.md](docs/release-notes-v1.6.1.md))
- 서명 키는 `keystore/saebit-viewer.jks`에 고정 보관하며 **저장소에 커밋하지 않습니다.** 빌드는 항상 이 키를 씁니다.

> 폰에서 위 링크를 열어 내려받은 뒤 파일을 누르면 설치됩니다. 설치 버튼이 반응하지 않으면 삼성 **자동 차단(Auto Blocker)** 이 켜져 있는지 확인하고, 설정 > 보안 및 개인정보 보호에서 잠시 꺼 주세요.

## 주요 기능

| 기능 | 설명 |
|---|---|
| 파일 열기 | `ACTION_OPEN_DOCUMENT`로 `.pdf`, `.hwp`, `.hwpx`, `.xlsx`, `.xls`, `.csv`, `.docx`, `.txt`, `.zip` 선택. 다른 앱에서 공유(`ACTION_SEND`)·열기(`ACTION_VIEW`)도 지원 |
| 📷 카메라 연속 스캔 → PDF (v2.1.0) | 첫 화면 **`카메라 스캔`** 타일 → 시스템 카메라로 서류를 **1장~여러 장 연속 촬영**(`다음 장 찍기`, 띠에 번호순으로 쌓임, ✕로 빼기, `갤러리에서 추가`) → `완료` → **보정 · 순서** 화면에서 **`원본` / `문서 선명` / `흑백 스캔`** 필터 선택(기울기 자동 보정 ±8° · 대비/레벨 · 샤프닝 · Otsu 흑백 이진화 — 썸네일이 바로 바뀌어 확인 가능) → 순서·90° 회전 정리 → **`PDF 만들기`** → A4 한 쪽씩 담긴 PDF 생성·뷰어 열기(공유·인쇄·저장). 갤러리 사진 선택도 같은 보정·순서 파이프라인을 거침 |
| 🔤 글자 추출(OCR) → 한글 `.hwpx` (v2.1.0) | 첫 화면 **`글자 추출 → 한글`** 타일 → `카메라로 찍어 글자 추출` 또는 `갤러리 사진에서 글자 추출` → **Google ML Kit Text Recognition Korean(bundled, 오프라인)** 으로 한글·영문·숫자 인식 → 쪽마다 사진 미리보기 + **고칠 수 있는 글자 상자** → **`한글(.hwpx)로 만들기`**. 간격이 넓은 줄은 **표**로 묶고 단어 위치로 열을 채우며, 줄·문단·쪽 나눔·소제목을 살려 표준 HWPX(`mimetype` 저장 + `Contents/header.xml`·`section0.xml`·`content.hpf` 등) 생성 → **열어보기 / 공유 / 폰에 저장**. 만든 파일은 앱 뷰어로 표·글자가 그대로 보이고 `HwpxParser` 왕복 테스트로 검증 |
| ✨ 새빛 뷰어 Pro · 인앱 결제 (v2.3.0) | **기본 문서 열기·보기·검색·공유·인쇄와 새빛컨설팅 업무 안내·면허 체크리스트는 무료**로 유지하고, 고급 도구(카메라 스캔→PDF, 사진→PDF, 사진→한글(HWPX) OCR 표·그래프 복원, PDF 합치기·페이지 추출, 전자서명·도장 보관함)를 **새빛 뷰어 Pro** 혜택으로 묶습니다. 첫 화면 Pro 배너·바텀시트에서 **평생 이용권(일회성, `saebit_pro_lifetime` ₩19,000)** 또는 **월간 구독(`saebit_pro_monthly` ₩3,900/월)** 을 Google Play Billing v8 (`billing:8.0.0`)로 결제하고, **구매 복원**과 기능별 **1회 체험(미리보기)** 을 제공합니다. 미결제 상태에서 고급 도구를 누르면 Pro 안내 바텀시트가 뜹니다 |
| 🛡️ R8 코드·리소스 축소 (v2.3.0) | 릴리스 빌드에 `isMinifyEnabled = true` · `isShrinkResources = true`를 켜 DEX 난독화 0% 경고(2027-02 기한)를 해소했습니다. `proguard-rules.pro`에 HWP/HWPX(hwplib)·PDFBox·ML Kit 한국어 OCR(JNI)·Play Billing v8·Gson/kotlinx.serialization·WebView 브리지·커스텀 뷰 keep 규칙을 넣었고, Release APK 30.4MB(이전 34.5MB)로 줄었습니다 |
| 📱 상하단 시스템 바 여백 · 버튼 글자 (v2.2.1) | Android 15+(targetSdk 36) Edge-to-Edge로 상단 상태바(시간·배터리)와 하단 내비게이션 바에 화면이 겹치던 문제를 고쳤습니다. 모든 화면(첫 화면·문서 뷰어·사진 선택·사진 보정/순서·카메라 스캔·OCR 결과·PDF 도구)의 루트 뷰에 상단(상태바+컷아웃)·하단(내비게이션 바+키보드 IME) 안전 여백을 주고, 상태바·내비게이션 바를 투명 + **어두운 아이콘**으로 맞췄습니다. 첫 화면 **`📝 한글(HWP·HWPX)` 버튼**은 두 줄(`한글(HWP·HWPX)` / `파일 열기`)·14sp로 다듬어 말줄임표 없이 온전히 보입니다 |
| 🖼️ OCR 표·그래프 복원 (v2.2.0) | 사진 속 **표를 편집 가능한 한글 표(`hp:tbl`)로**, **그래프·도표·그림·도장은 원래 Y위치에 크롭한 그림(`hp:pic`, `BinData/`)으로** 넣습니다. ML Kit OCR 좌표의 Y가 겹치는 줄을 행으로 묶고 X열 정렬이 반복되는 영역을 표로 검출(열 너비는 실제 좌표 간격 비례), 글자 상자·표 밖의 비백색 시각 영역을 연결 조각으로 찾아 PNG로 크롭·삽입. 결과 화면에 쪽별·전체 **문단·표·그림 개수 요약**과 **`새빛 뷰어로 열기`** 버튼. 오프라인 전용(서버비 0원) |
| 풀 로고 · 아이콘 통일 (v2.1.0) | `SAEBIT CONSULTING` 글자까지 들어간 **풀 로고**를 런처 아이콘(레거시·원형·적응형 전경 전 해상도), Play 스토어 512 아이콘, 첫 화면 왼쪽 맨 위 헤더 로고에 통일 적용 |
| UI 리뉴얼 (v2.1.0) | 첫 화면을 **`문서 열기`**(PDF·한글·모든 파일)와 **`문서 만들기 · 변환`**(카메라 스캔 · 사진→PDF · 글자 추출→한글 · PDF 합치기/빼기) 2×2 타일 + 면허 체크리스트 카드 + 최근 문서 카드로 재구성. 문서 보기·PDF 도구·사진 선택·보정/순서·상담 시트 모두 흰 상단 바·둥근 카드·밝은 상태 표시줄로 통일 |
| 카톡·문자 첨부파일 | 카카오톡·삼성 메시지의 `content://`/`file://` 첨부파일을 열 때 **앱 선택 목록에 뜸**. 확장자가 숨겨진 URI도 표시 이름 + 매직 바이트(`%PDF`, ZIP `PK`, OLE2 `D0 CF 11 E0` + `HWP Document File`/`Workbook`)로 형식을 판별 |
| 엑셀 뷰어 (v1.6) | `.xlsx`(OOXML)와 `.xls`(BIFF8/OLE2)를 직접 파싱해 **시트별 A4 표**로 표시. 상단에 시트 목록(눌러서 이동), **셀 병합(colspan/rowspan)·열 너비·셀 배경·굵은 글씨·가로 정렬**, 숫자 포맷(`#,##0`, `₩#,##0`, `0.0%`, `yyyy-mm-dd`, `"원"` 등)을 엑셀 화면 그대로 표시. 표가 넓으면 페이지 안에서 **가로 스크롤** |
| 워드 뷰어 (v1.6) | `.docx`의 문단·제목(Heading 1~6)·정렬·들여쓰기·줄 간격, **굵게/기울임/밑줄/취소선/글자색/형광색/글자 크기**, 글머리표·번호 목록, **표(병합·열 너비·셀 배경)**, 하이퍼링크, 본문 그림(내장 data URI)까지 HTML로 변환 |
| 텍스트 뷰어 (v1.6) | `.txt`를 **UTF-8 / EUC-KR(CP949) 자동 판별**해 깨짐 없이 표시(UTF-16 BOM도 지원). 줄바꿈·들여쓰기·빈 줄 그대로 |
| CSV/TSV (v1.6) | 쉼표·탭·세미콜론 자동 구분, 따옴표 안의 쉼표·줄바꿈 처리, EUC-KR 파일도 표로 표시 |
| ZIP 바로 열기 (v1.6) | `.zip`을 풀지 않고 **내부 파일 목록**을 보여 주고, 누르면 앱 뷰어로 바로 열림. **CP949 한글 파일명**도 깨지지 않음(중앙 디렉터리 원본 이름 바이트를 직접 해석). 그림 파일은 기본 갤러리로 열림 |
| 비밀번호 PDF (v1.6) | 암호가 걸린 PDF를 만나면 **비밀번호 입력창**을 띄우고, 맞으면 PDFBox로 복호화한 사본을 만들어 고해상도로 표시. 틀리면 다시 입력 안내 |
| 찾기 결과 정확히 표시 (v1.7 → v1.7.1) | PDF·HWP·HWPX·DOCX·XLSX·TXT 모두 **찾은 단어 자체에** 노란 형광 표시, 현재 결과는 주황색. PDF는 PDFBox 글자 좌표로 정확한 위치를 칠하고 부드럽게 이동. v1.7.1부터 표시 높이가 **화면에 그려진 글자 크기 그대로** (한컴에서 내보낸 PDF의 축소 좌표계·큰 제목·세로로 돌아간 표 라벨·90° 돌아간 페이지도 포함) |
| 글자 선택 · 복사 (v1.7) | **PDF도** 글자를 길게 누르면 단어가 선택되고 양쪽 핸들로 구역을 넓혀 **복사**. HWP·HWPX·DOCX·XLSX·TXT는 WebView 기본 길게 누르기 선택·복사 |
| 펜 도구 (v1.7) | **펜** 버튼 → 손가락으로 체크·밑줄·동그라미를 자유롭게 그리기. 파랑/빨강/검정, 굵기 3단계, 되돌리기, 전체 지우기, 완료. PDF는 페이지별 좌표로 저장하고 PDF로·공유·인쇄에도 펜을 그려 반영 |
| 문서 제목 바꾸기 (v1.7) | 상단 제목(또는 ✎)을 눌러 문서 표시 이름을 바꾸기. 바뀐 이름은 최근 목록에도 저장되고, ‘원래 이름으로’로 되돌릴 수 있음 |
| 하단 도구줄 정리 (v1.7) | 작게·더 크게·형광펜·메모·보기 설정 버튼을 빼고, **PDF로 · 검색 · 공유 · 도장/서명 · 인쇄 · 펜 · 다른 문서** 7개를 글자만으로 반듯하게 배치 (v1.7.2에서 도장/서명 추가) |
| PDF 변환 (v1.6) | HWP·HWPX·DOCX·XLSX·CSV·TXT 보기 화면에서 **PDF로** → A4 PDF 파일을 만들어 **공유(카톡·문자)** 하거나 **폰에 저장**(저장 위치 선택) |
| 사진 → PDF (v1.6 → v1.8) | 첫 화면의 **사진 여러 장 → PDF 하나로** → **앱 안 사진 선택 화면**(MediaStore 최신순 3열 격자)에서 고르기 → **순서·90° 회전 미리보기 화면**에서 위로/아래로·90° 회전·빼기로 정리 → 사진 한 장씩 A4 한 쪽(가로 사진은 가로 A4)으로 잘림·늘어남 없이 맞춰 **1개 PDF**로 생성 후 바로 열기·공유 |
| 앱 안 사진 선택 (v1.8) | 첫 화면의 **사진 여러 장 → PDF 하나로**가 시스템 선택기 대신 앱 안 사진 선택 화면을 엽니다. 휴대폰 사진을 **최신순**으로 보여 주고, 사진마다 **왼쪽 위 체크박스 + 선택 번호(1, 2, …)**, **오른쪽 위 흰 원형 돋보기** 버튼이 있습니다. **체크하기 전에** 돋보기를 눌러 **전체 화면**(두 손가락으로 최대 6배 확대)으로 서류 글씨를 먼저 확인할 수 있습니다. 아래에는 **고른 사진 미리보기 띠**(번호·✕로 빼기)와 큰 **`다음 (N장) · 순서/회전`** 버튼이 있고, 누르면 바로 순서·회전 화면으로 이어집니다. 처음에 사진 접근 권한(Android 13+ `READ_MEDIA_IMAGES` / Android 7~12 `READ_EXTERNAL_STORAGE`)을 요청하고, 허용하지 않으면 **`기본 사진 선택기로 열기`** 버튼으로 휴대폰 기본 선택기를 이용할 수 있습니다 |
| 앱 글꼴 Pretendard (v1.8) | 앱 전체 기본 글꼴을 무료 상용 안전 한글 글꼴 **Pretendard**(Regular·Medium·Bold, SIL Open Font License 1.1)로 바꿔 글씨가 더 또렷하고 현대적으로 보입니다. 첫 화면·문서 화면·사진 선택·순서 화면·대화상자의 제목·본문·버튼(프로그램으로 만든 글자 포함)에 적용됩니다 |
| 도장·서명 (v1.7.2) | **도장/서명** 버튼 → 갤러리 사진(흰 배경 자동 투명) 또는 **손가락으로 서명 그리기**로 도장·서명을 등록 → PDF 위 원하는 곳을 눌러 붙이고, 끌어서 옮기기·모서리 끌어 크기 조절·크게/작게·선택 지우기·되돌리기. 문서별로 저장되고 **PDF로·공유·인쇄에 그대로 구워짐** |
| PDF 합치기 · 페이지 골라 빼기 (v2.0.0) | 첫 화면 **`📑 PDF 합치기 · 페이지 골라 빼기`** → ① **PDF 여러 개를 하나로 합치기**(2개 이상 고르고 ▲▼ 순서 바꾸기·✕ 빼기·더 고르기 → `하나로 합치기`) 또는 ② **PDF에서 원하는 페이지만 빼기**(PDF 하나를 고르면 **쪽별 썸네일 3열 격자**와 체크박스, 전체 선택/해제 → `선택한 N쪽으로 새 PDF 만들기`). PDFBox로 실제 페이지를 복사해 글자·벡터·링크가 그대로 남고, 결과는 **공유(카톡·문자) / 폰에 저장**. 비밀번호 걸린 PDF는 안내 후 막힘 |
| 도장·서명 보관함 · 카메라 · 대비 보정 (v2.0.0) | **`도장/서명`** → **썸네일이 있는 ‘도장·서명 보관함’**. 갤러리 사진 · **카메라로 찍기** · 손가락 서명으로 만들고, 사진은 **미리보기 확인창**에서 **흰 배경 지우기 / 흰 배경 지우기 + 진하게(대비 보정) / 원본 그대로** 선택. 보관함에서 **이름 바꾸기·지우기** 가능. PDF 위 붙이기·이동·크기 조절과 PDF로·공유·인쇄 반영은 그대로 |
| 공사업 면허 체크리스트 기본 문서 · 새빛노트 (v2.0.0) | 앱에 **`새빛컨설팅_공사업면허_체크리스트.pdf`**(A4 3쪽) 기본 내장 — 전기·정보통신·소방시설·전문건설업의 신규등록·양도양수·분할합병·법인전환·기업진단 핵심 서류·기준·기한, 설계·감리업 제외, 대표전화 02-858-0775·카카오톡 상담·새빛노트 안내. 첫 화면 **`📋 공사업 면허 체크리스트 보기`** 버튼과 업무 안내 시트에서 열기, 시트에 **`📖 새빛노트 블로그 보기`**(`https://saebitgrow.com`) 추가 |
| 최신 한글(.hwpx) 표 보기 강화 (v2.0.0) | 문단 `pageBreak="1"` 마다 A4 카드 분리, 표 **colspan/rowspan**·열 너비·머리글 배경·테두리·안쪽 여백·쪽 여백·줄바꿈·특수문자 이스케이프를 실제 HWPX(10쪽·표 8개·셀 262개)로 검증. `.hwpx`/`.HWPX` 경로와 HWPX MIME(`application/haansofthwpx` 포함) 필터·선택기 보강 |
| 지문 잠금 (v1.7.2) | 설치·업데이트 후 **첫 실행에 한 번만** "지문 잠금을 켜시겠어요?" 질문(사용 안 함 / 지문 잠금 켜기). 사용 안 함이면 잠금 화면 없이 바로 열리고, 켜면 앱을 열 때와 백그라운드에서 돌아올 때 지문/화면 잠금으로 확인. 첫 화면의 **지문 잠금: 켜짐/꺼짐** 버튼으로 언제든 바꾸기 |
| 사진 속 링크 보기 (v1.7.3) | PDF(사진으로 만든 문서 포함) 한 쪽에 링크가 있으면 그 아래에 **작은 `사진 속 링크 보기` 버튼** 하나가 생깁니다. 누르면 그 쪽에서 찾은 링크가 **목록**으로 뜨고(1개면 1개, 여러 개면 전부), 목록의 링크를 누르면 브라우저에서 열립니다. 예전의 큰 "이 쪽의 링크를 누르면 열려요" 제목 + 링크마다 큰 버튼은 없앴습니다 |
| 새빛컨설팅 업무 안내 · 카톡 상담 (v1.9.0) | 첫 화면 헤더 아래에 **한 줄 브랜드 바**(`전기·소방·통신·전문건설 면허 컨설팅`)와 노란 **`💬 카톡 상담`** 버튼이 있습니다. 바를 누르면 **새빛컨설팅 업무 안내** 바텀시트가 열려 상호(새빛컨설팅 · 파트너 태양M&A) · 업무 안내(전기공사업·정보통신공사업·소방시설공사업·전문건설업 면허 컨설팅) · 주요 업무(신규등록·양도양수·분할합병·개인면허 법인전환·기업진단 서류 컨설팅, 설계·감리업 제외) · 대표전화 **02-858-0775**(눌러서 다이얼 화면) · **`💬 카카오톡 상담 요청`** 버튼(`https://pf.kakao.com/_xgsHlX/chat`)을 보여 줍니다. 카톡 버튼은 첫 화면에서 한 번에 연결됩니다 |
| 사진 불러오기 수정 (v1.8.1) | v1.8에서 **사진 순서 · 회전** 화면의 썸네일이 비고 돋보기에서 `사진을 크게 불러오지 못했어요.` 가 뜨던 문제를 고쳤습니다. 고른 사진을 **앱 개인 폴더로 먼저 복사**한 뒤 다음 화면으로 넘겨 사진 읽기 권한이 끊겨도 그대로 읽히고(순서·회전·PDF 모두 복사본 사용), 넘길 때 **ClipData + `FLAG_GRANT_READ_URI_PERMISSION`** 도 함께 전달합니다. 사진 읽기는 **파일 → 스트림 → 파일 디스크립터 → 임시 파일 복사 → ImageDecoder → MediaStore 썸네일** 순서로 재시도하고, 못 읽으면 그 칸에 **`사진을 불러오지 못했어요`**(눌러서 다시 시도)를 보여 줍니다. Android 14 **‘일부 사진만 허용’** 도 지원 |
| 사진 돋보기 (v1.7.3 → v1.8) | 사진 선택 격자와 사진 순서·회전 화면에서 사진마다 **오른쪽 위 돋보기 버튼** → 고른 회전 그대로 **전체 화면**으로 열려 두 손가락 확대(최대 6배)·끌어서 이동·두 번 눌러 확대/원래대로. 아래 미리보기는 그대로 둠 |
| 돋보기 아이콘 (v1.7.2) | 최근 문서 검색칸·문서 내 검색칸의 돋보기가 이모지(□×로 보이던 글자) 대신 **벡터 돋보기 아이콘** |
| 최근에 본 문서 (v1.5) | 첫 화면에 최근 연 문서를 **최신순 최대 20개**. 종류 뱃지(`PDF`/`HWP`/`HWPX`/`XLSX`/`XLS`/`CSV`/`DOCX`/`TXT`/`ZIP`), 표시 이름(바꾼 이름 우선), 열어본 시각, 크기 표시. 누르면 열기, ✕ 또는 길게 누르면 목록에서 삭제 |
| 최근 제목 검색 (v1.6) | 최근 목록 위 **파일 이름으로 찾기** 입력칸(돋보기 아이콘)에 글자를 넣으면 **실시간 필터링** |
| 카톡 문서도 다시 열기 (v1.5) | 열 때 앱 내부 `filesDir/recent_docs/docs/`에 사본을 보관(최대 20개)하고 `takePersistableUriPermission`도 시도해, 임시 권한이 만료돼도 목록에서 다시 열림 |
| 즐겨찾기 ⭐ (v1.5) | 각 줄의 ☆/★로 **맨 위 고정**. 다시 열어도 ⭐ 유지 |
| 문서 내 검색 (v1.5→v1.7) | 도구줄 **검색** → 이전/다음 이동. v1.7부터 모든 형식에서 **찾은 단어 자체에** 노란/주황 표시 (PDF는 PDFBox 글자 좌표 기반 정확 표시) |
| 공유 📤 · 인쇄 🖨 (v1.5) | `FileProvider`로 안전하게 공유, `PrintManager`로 인쇄/‘PDF로 저장’ |
| PDF 뷰어 | `PdfRenderer` 고해상도 렌더링 + **핀치 줌(1~5배)·드래그**, 쪽마다 **사진 속 링크 보기** 버튼(링크 목록). v1.7부터 PDFBox 글자 좌표 레이어로 찾기 강조·길게 눌러 선택·복사·펜 지원 |
| HWP/HWPX 뷰어 | 한글 5.0 바이너리(`.hwp`)와 `.hwpx`를 **A4 흰 종이 카드**로 렌더링. 문단 정렬·글자 크기/색/굵기/밑줄/취소선, 표 병합·열 너비·셀 배경·테두리, 본문 이미지, 문서 속 링크 |
| 큰 글씨 UI | 버튼 54~96dp, 글씨 15~26sp, 고대비. 버튼 글씨는 좁은 화면에서도 한 줄 자동 맞춤 |
| 브랜드 (v2.1.0) | 런처 아이콘·Play 아이콘·첫 화면 헤더 모두 **풀 로고(문양 + `SAEBIT CONSULTING`)** 로 통일. 첫 화면은 [풀 로고 + ‘새빛 문서 뷰어’] → [브랜드 바] → [`문서 열기` 카드] → [`문서 만들기 · 변환` 2×2 타일] → [체크리스트 카드] → [최근 목록] |

## 폴더 구조

```
MomDocViewer/
├─ .github/workflows/build-apk.yml   # GitHub Actions: assembleDebug → app-debug.apk 아티팩트 업로드
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
├─ tools/test-fixtures/generate.py   # 테스트용 엑셀·워드·ZIP·암호 PDF·한글 PDF 생성 스크립트
└─ app/
   ├─ build.gradle.kts
   └─ src/
      ├─ main/
      │  ├─ AndroidManifest.xml       # DocumentActivity(VIEW/SEND) + FileProvider
      │  ├─ java/com/saebit/viewer/
      │  │  ├─ App.kt                 # PDFBox 리소스 초기화
      │  │  ├─ AppInsets.kt          # (v2.2.1) 상태바·컷아웃·내비게이션 바·IME 인셋 → 루트 padding · 밝은 바 아이콘(단위 테스트)
      │  │  ├─ ProEntitlement.kt     # (v2.3.0) 새빛 뷰어 Pro 상품 ID·기능 구분·권한/체험 상태·구매 판정 규칙(단위 테스트)
      │  │  ├─ ProBilling.kt         # (v2.3.0) Google Play Billing v8 (`billing:8.0.0`) 래퍼(상품 조회·결제·복원·acknowledge)
      │  │  ├─ ProSheet.kt           # (v2.3.0) Pro 안내/구매 바텀시트 · ProGate(잠금 관문) · 1회 체험
      │  │  ├─ MainActivity.kt        # 홈 화면(열기 버튼·사진→PDF·최근 목록·검색·⭐)
      │  │  ├─ PhotoPickerActivity.kt # (v1.8) 앱 안 사진 선택(MediaStore 최신순 격자·체크박스·번호·돋보기·아래 미리보기)
      │  │  ├─ PhotoPickerModels.kt   # (v1.8) GalleryPhoto 정렬, 권한 규칙, 선택 순서/번호 상태(단위 테스트)
      │  │  ├─ PhotoZoomDialog.kt     # (v1.8) 전체 화면 돋보기 창(최대 6배 확대) — 사진 선택·순서 화면 공용
      │  │  ├─ PhotoCache.kt          # (v1.8.1) 고른 사진을 앱 개인 폴더로 먼저 복사(권한 끊김 대비) · 파일 이름/정리 규칙(단위 테스트)
      │  │  ├─ PhotoShare.kt          # (v1.8.1) 사진 URI를 넘길 때 ClipData + 읽기 권한 함께 전달(단위 테스트)
      │  │  ├─ ConsultingInfo.kt      # (v1.9.0) 새빛컨설팅 대표전화 다이얼 주소·카카오톡 채널 주소(단위 테스트)
      │  │  ├─ ChecklistDoc.kt       # (v2.0.0) 기본 내장 면허 체크리스트 PDF 꺼내기·뷰어 열기(단위 테스트)
      │  │  ├─ PdfToolkit.kt         # (v2.0.0) PDF 합치기·페이지 골라 빼기 (PDFBox, 단위 테스트)
      │  │  ├─ PdfToolsActivity.kt   # (v2.0.0) PDF 합치기·쪽별 썸네일 선택 화면
      │  │  ├─ ScanFilter.kt         # (v2.1.0) 원본·문서 선명·흑백 스캔 필터 + 기울기 자동 보정·레벨·Otsu 계산(단위 테스트)
      │  │  ├─ ScanCaptureActivity.kt # (v2.1.0) 카메라 연속 촬영·갤러리 추가 화면
      │  │  ├─ OcrModels.kt          # (v2.1.0→v2.2.0) OCR 결과 모델 + 문단·표·그림 배치(OcrLayout) · 요약(단위 테스트)
      │  │  ├─ OcrTables.kt         # (v2.2.0) Y행 묶음 + X열 정렬 반복으로 표 검출 · 열 너비 계산(단위 테스트)
      │  │  ├─ OcrFigures.kt        # (v2.2.0) 그래프·그림·도장 영역 검출·크롭·PNG 인코딩(OcrFigureDetector·PngEncoder, 단위 테스트)
      │  │  ├─ OcrEngine.kt          # (v2.1.0) ML Kit Korean(bundled) 글자 인식기 래퍼
      │  │  ├─ HwpDocument.kt        # (v2.1.0→v2.2.0) OCR 결과를 한글 문서 블록(문단·표·그림)으로 담는 모델
      │  │  ├─ HwpxWriter.kt         # (v2.1.0→v2.2.0) 문단·표·그림 → 표준 HWPX ZIP 생성(뼈대 패치, BinData·manifest·hp:pic, 순수 Kotlin·단위 테스트)
      │  │  ├─ OcrReviewActivity.kt  # (v2.1.0→v2.2.0) 글자 추출 결과 편집·요약·한글(.hwpx) 생성·공유·저장·열기 화면
      │  │  ├─ AppFonts.kt            # (v1.8) Pretendard Regular/Medium/Bold 글꼴 도우미
      │  │  ├─ DocumentActivity.kt    # 보기·검색(정확 강조)·글자 선택 복사·펜·제목 편집·공유·인쇄·PDF 변환·ZIP 목록
      │  │  ├─ FileTypeDetector.kt    # PDF/HWP/HWPX/XLSX/XLS/CSV/DOCX/TXT/ZIP 판별
      │  │  ├─ DocHtml.kt             # 공용 A4 HTML/CSS(서식·표·이미지·테마·형광펜)
      │  │  ├─ DocTheme.kt            # 기본/세피아/다크 읽기 모드 CSS
      │  │  ├─ HwpParser.kt           # HWP 5.0(.hwp) → HTML (hwplib)
      │  │  ├─ HwpxParser.kt          # HWPX → HTML (v2.0.0: pageBreak 쪽 나눔·표 병합 강화)
      │  │  ├─ DocxParser.kt          # DOCX(OOXML) → HTML (제목·서식·목록·표·이미지·링크)
      │  │  ├─ XlsxParser.kt          # XLSX(zip+XML, SAX) → 시트 HTML
      │  │  ├─ XlsParser.kt           # XLS(BIFF8) → 시트 HTML
      │  │  ├─ Ole2File.kt            # OLE2(CFB) 컨테이너 리더(FAT/DIFAT/미니스트림)
      │  │  ├─ SheetHtml.kt           # 스프레드시트 → 표 HTML(병합·열 너비·숫자 정렬)
      │  │  ├─ ExcelNumberFormat.kt   # 엑셀 숫자/날짜 서식 엔진(#,##0, ₩, %, yyyy-mm-dd)
      │  │  ├─ CsvParser.kt           # CSV/TSV 파서
      │  │  ├─ TxtParser.kt           # 텍스트 문서
      │  │  ├─ TextDecoder.kt         # UTF-8 / CP949(EUC-KR) / UTF-16 자동 판별
      │  │  ├─ ZipArchive.kt          # ZIP 중앙 디렉터리 리더(한글 파일명·압축 해제)
      │  │  ├─ PdfPassword.kt         # 암호 PDF 감지·복호화(PDFBox)
      │  │  ├─ PdfPageGeometry.kt     # 사진 → A4 배치 계산
      │  │  ├─ ImagesToPdf.kt         # 사진 여러 장 → PDF 1개(PdfDocument, EXIF 회전)
      │  │  ├─ HtmlToPdf.kt           # 보기 화면 → A4 PDF 캡처·저장
      │  │  ├─ DocNotesStore.kt       # 문서별 옛 형광펜·메모 저장(기존 데이터 호환)
      │  │  ├─ HtmlHighlighter.kt     # 저장한 형광펜을 문서 HTML에 다시 적용
      │  │  ├─ PdfTextLayout.kt      # (v1.7) PDFBox 글자 좌표 추출·정확한 찾기 위치·단어 선택 도우미
      │  │  ├─ PdfPageView.kt         # (v1.7) PDF 페이지 위 찾기 강조·펜·글자 선택 뷰
      │  │  ├─ PenStrokeStore.kt      # (v1.7) 문서별 펜 획 저장
      │  │  ├─ PdfStrokeAnnotator.kt  # (v1.7) 펜을 그린 PDF 사본 만들기(PDF로·공유·인쇄)
      │  │  ├─ WebDocScript.kt        # (v1.7) WebView 주입용 찾기 강조·펜 레이어 스크립트
      │  │  ├─ RecentDocsStore.kt     # 최근 문서 저장(최대 20, 중복 제거, ⭐, 내부 사본, 바꾼 제목)
      │  │  ├─ RecentFormat.kt        # 최근 목록 시각·크기 표기
      │  │  ├─ PhotoOrderActivity.kt / PhotoOrderState.kt / ZoomPhotoView.kt / PhotoZoomMath.kt  # 사진 순서·회전·돋보기
      │  │  ├─ PdfSearch.kt / PdfLinkExtractor.kt / ZoomablePdfLayout.kt
      │  │  └─ LocalFileCache.kt      # content:// → 임시 파일(ZIP·PDFBox용)
      │  ├─ java/javax/xml/bind/DatatypeConverter.java  # Android에 없는 javax.xml.bind 최소 스텁
      │  └─ res/
      │     ├─ layout/ activity_main.xml, activity_document.xml, item_recent.xml, activity_photo_order.xml, activity_photo_picker.xml (v1.8), item_picker_selected.xml (v1.8), view_consulting_sheet.xml (v1.9.0), activity_pdf_tools.xml (v2.0.0)
      │     ├─ font/ pretendard_regular.ttf, pretendard_medium.ttf, pretendard_bold.ttf, pretendard.xml  # (v1.8) Pretendard OFL-1.1
      │     ├─ assets/fonts/Pretendard-OFL.txt  # (v1.8) 글꼴 라이선스 사본(APK에 포함)
      │     ├─ layout/ activity_scan_capture.xml (v2.1.0), activity_ocr_review.xml (v2.1.0), item_scan_page.xml (v2.1.0)
      │     ├─ drawable-*/ ic_ui_*.png (v2.1.0 타일 아이콘), ic_saebit_logo.png (v2.1.0 풀 로고 헤더)
      │     ├─ assets/ 새빛컨설팅_공사업면허_체크리스트.pdf (+ ASCII saebit_license_checklist.pdf)  # (v2.0.0) 기본 내장 체크리스트
      │     ├─ assets/hwpx_skeleton.hwpx  # (v2.1.0) 한컴 빈 문서 뼈대 — OCR→HWPX 생성에 사용
      │     ├─ xml/file_paths.xml     # FileProvider: share_out / exports / inbox / annotated(v1.7) / stamp_camera(v2.0.0) / scan_camera(v2.1.0)
      │     └─ drawable/… values/…    # 배경·뱃지 드로어블, 색/문자열/테마
      └─ test/
         ├─ java/com/saebit/viewer/
         │  ├─ XlsxParserTest.kt / XlsParserTest.kt      # 엑셀(공유 문자열·숫자 서식·병합)
         │  ├─ ExcelNumberFormatTest.kt                  # 숫자/통화/퍼센트/날짜 서식
         │  ├─ SheetHtmlTest.kt                          # 표 HTML·병합·자르기 안내
         │  ├─ DocxParserTest.kt                         # 제목·서식·목록·표·이미지
         │  ├─ CsvAndTextParserTest.kt                   # CSV/TSV·UTF-8/EUC-KR 판별
         │  ├─ ZipArchiveTest.kt                         # CP949 파일명·압축 해제
         │  ├─ PdfPasswordTest.kt                        # 암호 PDF 감지·오답·복호화
         │  ├─ PdfPageGeometryTest.kt                    # 사진→A4 배치
         │  ├─ HtmlHighlighterTest.kt / DocNotesStore    # 형광펜·메모 저장·재적용
         │  ├─ HwpParserTest.kt / HwpxParserTest.kt / DocHtmlTest.kt
         │  ├─ PdfTextLayoutTest.kt / PenStrokeStoreTest.kt / PdfStrokeAnnotatorTest.kt  # v1.7 · v1.7.1(글자 높이)
         │  ├─ RecentDocsStoreTest.kt / RecentFormatTest.kt / PdfSearchTest.kt
         │  ├─ PhotoSelectionStateTest.kt / PhotoPickerModelsTest.kt / PretendardFontTest.kt  # (v1.8) 선택 번호·정렬·권한·글꼴 파일 검증
         │  ├─ PhotoShareTest.kt / PhotoCacheTest.kt  # (v1.8.1) URI 권한 전달·복사본 이름/정리 규칙 검증
         │  ├─ ConsultingInfoTest.kt  # (v1.9.0) 업무 안내 문구·전화/카톡 주소·브랜드 바·시트 연결 검증
         │  ├─ PdfToolkitTest.kt / HwpxRealChecklistTest.kt / StampImageV2Test.kt / V2FeaturesTest.kt  # (v2.0.0) PDF 합치기·추출, 실제 HWPX 표, 도장 옵션, 4대 기능 연결 검증
         │  ├─ HwpxWriterTest.kt  # (v2.1.0) HWPX 생성 → HwpxParser 왕복, OCR 표/문단 배치, 스캔 필터·기울기 계산 검증
         │  ├─ V21FeaturesTest.kt # (v2.1.0) 버전·ML Kit·풀 로고·홈 타일·스캔/OCR 연결·리소스 무결성 검증
         │  ├─ V221SystemBarsTest.kt # (v2.2.1) 인셋 padding 계산 · 7개 Activity 배선 · HWPX 버튼 두 줄 · 버전 2.2.1
         │  ├─ V23ProTest.kt # (v2.3.0) Pro 상품 ID·권한/체험 상태·구매 판정 규칙 · BILLING 권한 · R8/keep 규칙 · 고급 도구 잠금 배선 검증
         │  ├─ V22OcrTableFigureTest.kt # (v2.2.0) 픽스처 비트맵 표·그래프·도장 → HWPX → HwpxParser 왕복, 표/그림 검출 단위 검증
         └─ resources/  # generate.py로 만든 테스트 문서들 + hwpx_skeleton.hwpx (v2.1.0) + ocr-page-fixture.png/.lines.txt (v2.2.0)
```

## 빌드 방법

### 1) GitHub Actions로 자동 빌드

`.github/workflows/build-apk.yml`이 `main` 푸시·PR·수동 실행에서 `assembleDebug`를 돌리고 APK를 아티팩트로 올립니다.

### 2) Android Studio에서 직접 빌드

1. Android Studio에서 이 폴더를 엽니다. (Gradle 동기화 시 JDK 17 필요)
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)**
3. `app/build/outputs/apk/debug/app-debug.apk` 생성

### 3) 명령줄에서 빌드

JDK 17과 Android SDK(플랫폼 34, 빌드 도구 34.0.0)가 설치된 상태에서:

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew clean assembleDebug testDebugUnitTest
# 결과: app/build/outputs/apk/debug/app-debug.apk

# 테스트용 문서를 다시 만들려면 (Python: openpyxl, xlsxwriter, xlwt, python-docx, pillow, pymupdf)
python3 tools/test-fixtures/generate.py
```

### 4) 서명 키 (중요 — 절대 바꾸지 말 것)

- 이 앱은 `keystore/saebit-viewer.jks`(별칭 `androiddebugkey`)로 서명합니다. `app/build.gradle.kts`의 `signingConfigs.fixed`가 이 키를 쓰도록 고정되어 있습니다.
- 키스토어는 `.gitignore`에 등록되어 있어 **공개 저장소에 올라가지 않습니다**. 이 저장소를 새 환경에서 빌드할 때는 이 파일을 그 자리에 두어야 기존 앱 위에 덮어쓰기 설치되는 APK가 나옵니다.
- 비밀번호는 기본 `android`이며, 필요하면 환경변수 `SAEBIT_KEYSTORE_PASSWORD` / `SAEBIT_KEY_ALIAS` / `SAEBIT_KEY_PASSWORD`로 바꿀 수 있습니다.
- 키가 바뀌면 폰에 설치된 앱을 지우기 전에는 업데이트가 되지 않습니다(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). `keystore/archive/saebit-viewer-alt-30e8ac.jks`는 v1.4~v1.6을 서명했던 키의 기록용 사본입니다.
- **Play Store 업로드용 AAB**: `fixed` 키는 인증서가 `CN=Android Debug`라 Play Console이 업로드를 거부하므로, `keystore/saebit-viewer-play-upload.jks`(별칭 `saebit-upload`, `CN=Saebit Consulting`)를 따로 만들어 두었습니다. 다만 `-PplayUpload`를 붙여 빌드할 때만 이 키를 쓰고, 평소 `bundleRelease`/APK 빌드는 기존 `fixed` 키 그대로입니다.
  ```
  SAEBIT_PLAY_UPLOAD_KEYSTORE="$SAEBIT_PLAY_UPLOAD_KEYSTORE" ./gradlew bundleRelease -PplayUpload
  ```
  키스토어 비밀번호는 볼트의 `SAEBIT_PLAY_UPLOAD_KEYSTORE`에 보관되어 있습니다(저장소에 커밋하지 않음).

## 어머님께 설치·사용 안내

1. 받은 `SaebitViewer-v2.1.0.apk` 파일을 폰으로 보냅니다(카카오톡 ‘나에게 보내기’ 등).
2. 휴대폰에서 파일을 눌러 설치합니다. **“출처를 알 수 없는 앱 설치 허용”**을 한 번 켜야 할 수 있습니다.
   - 예전 버전이 이미 설치돼 있으면 그대로 덮어쓰면 됩니다.
   - v1.4·v1.5·v1.6이 깔려 있어 “앱이 설치되지 않음”이 뜨면, **새빛 뷰어를 한 번 삭제한 뒤** 이 파일을 설치하세요. 그 다음부터는 삭제 없이 업데이트됩니다.
3. 홈 화면의 **새빛 뷰어** 아이콘을 누르면 풀 로고와 카드형 버튼들이 보입니다.
   - 맨 위 로고 아래 **한 줄 브랜드 바**(`전기·소방·통신·전문건설 면허 컨설팅`)를 누르면 **새빛컨설팅 업무 안내**(상호·업무·대표전화 02-858-0775·카카오톡 상담)가 열립니다. 옆의 노란 **`💬 카톡 상담`** 버튼은 누르면 바로 카카오톡 상담으로 연결됩니다.
   - **문서 열기**: 📄 **PDF 파일 열기** / 📝 **한글(HWP·HWPX) 파일 열기** / 📂 **모든 파일 열기** (엑셀·워드·텍스트·ZIP도 여기서)
   - **문서 만들기 · 변환** (2×2 타일)
     - 📷 **카메라 스캔** — 서류를 연달아 찍어 → `보정 · 순서`에서 `원본`/`문서 선명`/`흑백 스캔` 필터와 순서·회전을 고른 뒤 **PDF 만들기**
     - 🖼️ **사진 → PDF** — 휴대폰 사진 여러 장을 같은 보정·순서 화면에서 정리해 한 PDF로
     - 🔤 **글자 추출 → 한글** — 카메라·갤러리 사진에서 글자를 읽어(오프라인 ML Kit 한국어) 고친 뒤 **`한글(.hwpx)로 만들기`** → 열어보기 / 공유 / 폰에 저장
     - 📑 **PDF 합치기 · 빼기** — PDF 여러 개를 순서대로 하나로 합치거나, PDF 하나에서 남길 페이지만 골라 새 PDF로
   - 📋 **공사업 면허 체크리스트** — 앱에 들어 있는 3쪽 체크리스트를 바로 엽니다
4. 버튼 아래 **🕘 최근에 본 문서**가 보입니다.
   - 위의 **🔎 파일 이름으로 찾기**에 글자를 넣으면 원하는 문서만 남습니다.
   - 누르면 바로 열립니다. **☆는 ⭐(맨 위 고정)**, **✕는 목록에서 지우기**(원본은 지워지지 않음).
5. 문서를 연 뒤
   - **제목을 누르면** 문서 표시 이름을 바꿀 수 있습니다(✎). 바꾼 이름은 최근 목록에도 남습니다.
   - **PDF로**: 엑셀·워드·한글 문서를 PDF로 만들어 카톡으로 보내거나 폰에 저장합니다.
   - **검색**: 찾을 글자를 넣으면 찾은 단어에 노랗게 표시되고 현재 결과는 주황색입니다. ‘이전/다음’으로 이동합니다.
   - **공유 · 인쇄 · 다른 문서**는 아래쪽 두 번째 줄에 있습니다.
6. **펜** 버튼을 누르면 손가락으로 체크·밑줄·동그라미를 그릴 수 있습니다.
   - 파랑/빨강/검정 색, 굵기(가늘게·보통·굵게), 되돌리기, 전체 지우기를 펜 도구줄에서 고릅니다.
   - 다 그렸으면 **완료**를 누릅니다. 펜 표시는 문서별로 저장되고, PDF는 ‘PDF로·공유·인쇄’에도 함께 그려집니다.
7. **PDF도 글자를 길게 누르면** 단어가 선택되고, 양쪽 핸들로 범위를 넓혀 상단의 **복사**를 누르면 복사됩니다. 한글·워드·엑셀·텍스트는 글자를 길게 눌러 선택·복사합니다.
8. **두 손가락으로 벌리면** 문서가 커지고, 손가락으로 끌어서 옮길 수 있습니다.
9. **사진 여러 장 → PDF 하나로**를 누르면 **사진 고르기** 화면이 열립니다(처음 한 번 사진 접근 권한을 허용해 주세요).
   - 휴대폰 사진이 **최신순**으로 보입니다. 사진 **오른쪽 위 돋보기**를 누르면 체크하기 전에 그 사진이 전체 화면으로 열려 서류 글씨를 먼저 확인할 수 있습니다(두 손가락으로 최대 6배, **닫기**로 돌아오기).
   - 고를 사진은 **왼쪽 위 네모**를 눌러 체크합니다. 고른 순서대로 **1, 2, 3…** 번호가 붙고 아래 미리보기 띠에 차례로 쌓입니다(미리보기의 ✕를 누르면 빼기).
   - 다 고른 뒤 **`다음 (N장) · 순서/회전`**을 누르면 순서·회전 화면으로 넘어갑니다. 거기서도 사진마다 돋보기로 확인할 수 있습니다.
   - 권한을 허용하지 않았다면 **`기본 사진 선택기로 열기`**를 눌러 휴대폰 기본 사진 선택기로 고를 수 있습니다.

> 참고: 열기 암호가 걸린 `.hwp`와 한글 2.0~3.0 시절의 아주 오래된 `.hwp`, 예전 워드 `.doc`는 열 수 없고 그 이유를 화면에 안내합니다. PDF는 비밀번호를 입력하면 열립니다. 한글/워드에서 ‘다른 이름으로 저장 → HWPX/DOCX/PDF’로 저장하면 열립니다.

## 라이선스 메모

- 링크·텍스트 추출· PDF 복호화: [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache License 2.0)
- HWP 5.0 파싱: [hwplib](https://github.com/neolord0/hwplib) (Apache License 2.0, 내부에 리패키지된 Apache POI 포함)
- XLSX/XLS/DOCX/CSV/ZIP 파싱: 이 저장소에서 직접 구현(외부 라이브러리 없음, JDK/Android 기본 XML·ZIP API 사용)
- UI: AndroidX / Material Components (Apache License 2.0)
- 앱 글꼴: [Pretendard](https://github.com/orioncactus/pretendard) (v1.3.9, SIL Open Font License 1.1 · 라이선스 전문 `app/src/main/assets/fonts/Pretendard-OFL.txt`)
- 사진·스캔 글자 추출(OCR): [Google ML Kit Text Recognition Korean (bundled)](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) (`com.google.mlkit:text-recognition-korean:16.0.1`, ML Kit Terms of Service · 모델 내장으로 오프라인 동작)
- v2.1.0부터 OCR 네이티브 라이브러리 포함으로 APK/AAB에는 실제 휴대폰용 ABI(`arm64-v8a`, `armeabi-v7a`)만 들어갑니다(x86/x86_64 에뮬레이터용 제외). GitHub APK 34.5MB · Play 신규 설치 19.2MB.
- v2.2.0 표·그림 복원은 추가 라이브러리·서버 없이 순수 Kotlin(Deflater PNG 인코딩 포함)으로 구현했습니다.
