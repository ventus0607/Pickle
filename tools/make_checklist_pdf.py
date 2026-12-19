# -*- coding: utf-8 -*-
"""v2.0.0 — 앱 기본 내장 문서 `새빛컨설팅_공사업면허_체크리스트.pdf` 생성 스크립트.

A4 3쪽짜리 깔끔한 체크리스트를 reportlab 으로 만든다.
- 전기공사업 · 정보통신공사업 · 소방시설공사업 · 전문건설업
- 신규등록 / 양도양수 / 분할합병 / 개인면허 → 법인전환 / 기업진단
- 설계·감리업 제외, 카카오톡 상담 · 대표전화 02-858-0775 · 새빛노트(saebitgrow.com) 안내 포함

숫자·기한은 2026-12-19 기준 `work/kmong_pack_a/공사업_실무_신고_서식_체크리스트.hwpx`
(law.go.kr 원문 대조)의 내용을 그대로 줄여 옮겼다. 법령이 바뀌면 이 파일을 다시 만들어
`app/src/main/assets/` 에 덮어쓰면 된다.

실행:  python3 projects/MomDocViewer/tools/make_checklist_pdf.py
"""
from __future__ import annotations

import os
from pathlib import Path

from reportlab.lib.pagesizes import A4
from reportlab.lib.colors import HexColor, white
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

ROOT = Path(__file__).resolve().parents[1]
FONT_DIR = ROOT / "app" / "src" / "main" / "res" / "font"
OUT = ROOT / "app" / "src" / "main" / "assets" / "새빛컨설팅_공사업면허_체크리스트.pdf"

pdfmetrics.registerFont(TTFont("KR", str(FONT_DIR / "pretendard_regular.ttf")))
pdfmetrics.registerFont(TTFont("KR-M", str(FONT_DIR / "pretendard_medium.ttf")))
pdfmetrics.registerFont(TTFont("KR-B", str(FONT_DIR / "pretendard_bold.ttf")))

W, H = A4
L, R = 46, W - 46
NAVY = HexColor("#0F1E3D")
NAVY_SOFT = HexColor("#1B2F57")
CYAN = HexColor("#00A8B5")
MINT = HexColor("#9FE8EE")
INK = HexColor("#111827")
GRAY = HexColor("#5A6473")
LIGHT = HexColor("#F4F6F9")
LINE = HexColor("#D5DBE4")
SOFT = HexColor("#E8EEF7")
GOLD_BG = HexColor("#F7ECC8")
GOLD = HexColor("#8A6600")
RED = HexColor("#B3261E")
TITLE = "새빛컨설팅_공사업면허_체크리스트"


def wrap(text: str, font: str, size: float, width: float) -> list[str]:
    """글자 단위 줄바꿈(한글·영문 혼용)."""
    lines: list[str] = []
    for paragraph in str(text).split("\n"):
        cur = ""
        for ch in paragraph:
            if pdfmetrics.stringWidth(cur + ch, font, size) > width and cur:
                lines.append(cur)
                cur = ch
            else:
                cur += ch
        lines.append(cur)
    return lines or [""]


class Doc:
    def __init__(self) -> None:
        self.c = canvas.Canvas(str(OUT), pagesize=A4)
        self.c.setTitle("새빛컨설팅 공사업 면허 체크리스트")
        self.c.setAuthor("새빛컨설팅")
        self.c.setSubject("전기·정보통신·소방시설·전문건설업 면허 신규등록·양도양수·분할합병·법인전환·기업진단 핵심 서류 체크리스트")
        self.page = 0

    # ---- page furniture -------------------------------------------------------------
    def new_page(self, subtitle: str, first: bool = False) -> float:
        c = self.c
        if self.page > 0:
            c.showPage()
        self.page += 1
        # header band
        band_h = 92 if first else 60
        c.setFillColor(NAVY)
        c.rect(0, H - band_h, W, band_h, stroke=0, fill=1)
        c.setFillColor(CYAN)
        c.rect(0, H - band_h - 4, W, 4, stroke=0, fill=1)
        c.setFillColor(MINT)
        c.setFont("KR-M", 8.5)
        c.drawString(L, H - 24, "SAEBIT CONSULTING  |  새빛노트  |  saebitgrow.com")
        if first:
            c.setFillColor(white)
            c.setFont("KR-B", 21)
            c.drawString(L, H - 50, "공사업 면허 체크리스트")
            c.setFillColor(MINT)
            c.setFont("KR-M", 11.5)
            c.drawString(L, H - 70, "전기 · 정보통신 · 소방시설 · 전문건설업  |  신규등록 · 양도양수 · 분할합병 · 법인전환 · 기업진단")
        else:
            c.setFillColor(white)
            c.setFont("KR-B", 14.5)
            c.drawString(L, H - 42, subtitle)
        y = H - band_h - 26
        return y

    def footer(self) -> None:
        c = self.c
        c.setStrokeColor(LINE)
        c.setLineWidth(0.6)
        c.line(L, 44, R, 44)
        c.setFillColor(GRAY)
        c.setFont("KR", 7.4)
        c.drawString(L, 31, "새빛컨설팅 · 파트너 태양M&A  |  대표전화 02-858-0775  |  카카오톡 상담 pf.kakao.com/_xgsHlX/chat  |  새빛노트 https://saebitgrow.com")
        c.drawRightString(R, 31, f"{self.page}")
        c.setFont("KR", 6.8)
        c.drawString(L, 20, "※ 참고용 체크리스트이며 법률·세무 자문이 아닙니다. 제출 전 관할 기관의 최신 서식과 법령 원문(law.go.kr)을 확인하세요.")

    def save(self) -> None:
        # 각 쪽 끝에서 footer() 를 이미 그렸다.
        self.c.showPage()
        self.c.save()

    # ---- building blocks ------------------------------------------------------------
    def gap(self, y: float, h: float) -> float:
        return y - h

    def section(self, y: float, num: str, title: str, note: str | None = None) -> float:
        c = self.c
        c.setFillColor(CYAN)
        c.roundRect(L, y - 19, 22, 20, 4, stroke=0, fill=1)
        c.setFillColor(white)
        c.setFont("KR-B", 10.5)
        c.drawCentredString(L + 11, y - 12.5, num)
        c.setFillColor(NAVY)
        c.setFont("KR-B", 12.5)
        c.drawString(L + 30, y - 13, title)
        y -= 27
        if note:
            c.setFillColor(GRAY)
            c.setFont("KR", 7.8)
            for ln in wrap(note, "KR", 7.8, R - L):
                c.drawString(L, y, ln)
                y -= 10.5
        return y - 3

    def bullets(self, y: float, items: list[str], size: float = 8.6, color=INK, font="KR") -> float:
        c = self.c
        for item in items:
            lines = wrap(item, font, size, R - L - 12)
            c.setFillColor(CYAN)
            c.circle(L + 4, y + 2.4, 1.7, stroke=0, fill=1)
            c.setFillColor(color)
            c.setFont(font, size)
            for i, ln in enumerate(lines):
                c.drawString(L + 12, y, ln)
                y -= size * 1.38
            y -= 2.6
        return y

    def table(
        self,
        y: float,
        widths: list[float],
        header: list[str],
        rows: list[list[str]],
        size: float = 7.8,
        header_size: float = 7.8,
        check_col: int | None = None,
        zebra: bool = True,
        row_pad: float = 5.0,
    ) -> float:
        c = self.c
        total = sum(widths)
        scale = (R - L) / total
        cols = [w * scale for w in widths]
        xs = [L]
        for w in cols:
            xs.append(xs[-1] + w)

        def draw_row(values: list[str], is_header: bool) -> None:
            nonlocal y
            pad = 4.5 if is_header else row_pad
            if is_header:
                c.setFillColor(NAVY_SOFT)
                c.rect(L, y - 20, R - L, 20, stroke=0, fill=1)
                c.setFillColor(white)
                c.setFont("KR-B", header_size)
                for i, v in enumerate(values):
                    c.drawString(xs[i] + 4.5, y - 13.5, v)
                y -= 20
                return
            wrapped = [wrap(v, "KR", size, cols[i] - 9) for i, v in enumerate(values)]
            n_lines = max(len(w) for w in wrapped)
            h = max(17.0, n_lines * size * 1.36 + 7.5)
            if zebra:
                c.setFillColor(LIGHT if (draw_row.idx % 2 == 0) else white)
                c.rect(L, y - h, R - L, h, stroke=0, fill=1)
            draw_row.idx += 1
            c.setStrokeColor(LINE)
            c.setLineWidth(0.5)
            c.line(L, y - h, R, y - h)
            c.setFillColor(INK)
            for i, lines in enumerate(wrapped):
                if i == check_col:
                    c.setStrokeColor(HexColor("#7A8598"))
                    c.setLineWidth(0.9)
                    c.rect(xs[i] + cols[i] / 2 - 5, y - h / 2 - 5, 10, 10, stroke=1, fill=0)
                    continue
                font = "KR-M" if i == 0 else "KR"
                c.setFont(font, size)
                c.setFillColor(INK)
                ty = y - 4.5 - size
                for ln in lines:
                    c.drawString(xs[i] + 4.5, ty, ln)
                    ty -= size * 1.36
            y -= h

        draw_row.idx = 0  # type: ignore[attr-defined]
        draw_row(header, True)
        for r in rows:
            draw_row(r, False)
        c.setStrokeColor(LINE)
        c.setLineWidth(0.5)
        c.rect(L, y, R - L, 0, stroke=0, fill=0)
        return y - 10

    def info_box(self, y: float, title: str, lines: list[str], bg=SOFT, ink=INK, accent=CYAN) -> float:
        c = self.c
        body_size = 8.2
        wrapped = [wrap(t, "KR", body_size, R - L - 30) for t in lines]
        height = 20 + sum(len(w) * body_size * 1.4 for w in wrapped) + 8 * (len(wrapped) - 1) + 10
        c.setFillColor(bg)
        c.roundRect(L, y - height, R - L, height, 6, stroke=0, fill=1)
        c.setFillColor(accent)
        c.rect(L, y - height, 4, height, stroke=0, fill=1)
        c.setFillColor(NAVY)
        c.setFont("KR-B", 9.2)
        c.drawString(L + 14, y - 15, title)
        ty = y - 29
        for w in wrapped:
            c.setFillColor(ink)
            c.setFont("KR", body_size)
            for ln in w:
                c.drawString(L + 14, ty, ln)
                ty -= body_size * 1.4
            ty -= 8
        return y - height - 10


def build() -> None:
    OUT.parent.mkdir(parents=True, exist_ok=True)
    d = Doc()

    # =================================================================================
    # PAGE 1 — 표지 + 신규등록
    # =================================================================================
    y = d.new_page("", first=True)
    c = d.c
    c.setFillColor(GRAY)
    c.setFont("KR", 8.6)
    intro = ("처음 면허를 받을 때, 양도·양수·분할합병·개인면허 법인전환을 할 때, 기업진단을 준비할 때 "
             "꼭 챙겨야 하는 핵심 서류만 한 장씩 정리했습니다. 왼쪽 네모(□)에 하나씩 표시하며 준비하세요. "
             "이 체크리스트는 전기공사업·정보통신공사업·소방시설공사업·전문건설업만 다루며 설계업·감리업은 대상이 아닙니다.")
    for ln in wrap(intro, "KR", 8.6, R - L):
        c.drawString(L, y, ln)
        y -= 12
    y -= 8

    y = d.section(y, "1", "신규등록 — 업종별 자본금 · 기술인력 · 기업진단 기준", "전기·정보통신·소방은 협회 접수 후 시·도 보고, 전문건설업은 시·도지사 직접 등록입니다. 아래 금액·기간은 2026. 12. 19. 기준 법령 원문 대조 값입니다.")
    y = d.table(
        y,
        widths=[70, 150, 150, 150, 34],
        header=["구분", "전기공사업", "정보통신공사업", "소방시설공사업", "확인"],
        size=7.5,
        header_size=7.8,
        check_col=4,
        rows=[
            ["자본금", "1억 5천만원 이상\n(법인: 납입·실질 각각)", "1억 5천만원 이상\n(법인: 납입·실질 각각)", "1억원 이상\n(법인 1억원 / 개인 자산평가액)", ""],
            ["기업진단\n기준일", "신청 전일부터 역산\n30일 이내", "신청일 전일부터 역산\n45일 이내 (서류 30일 내)", "신청 전일부터 역산\n90일 이내 (신설법인은 설립등기일)", ""],
            ["공제조합\n확인서", "전기공사공제조합 보증가능금액확인서\n자본금의 25% (3,750만원)", "정보통신공제조합 등 자본금확인서\n자본금의 10% (1,500만원)", "소방산업공제조합 등 자본금확인서\n자본금의 20% (2,000만원)", ""],
            ["기술인력", "전기공사기술자 3명 이상\n(1명 이상 기사·산업기사 이상)", "기술계 3명 이상(1명 중급 이상)\n+ 기능계 1명 이상(대체 가능)", "전문: 주된 인력 + 보조 2명 이상\n일반: 주된 1명 + 보조 1명 이상", ""],
            ["사무실", "공사업 운영 사무실\n(임대차계약서 사본 등)", "기술자 등이 항상 이용 가능한\n공간과 사무장비", "면적 기준 없음\n적법한 사업장 소재지·사무실", ""],
            ["서류 유효기간", "신청일 전 30일 이내 발행분", "신청일 전 30일 이내 발행분", "발급일 기준 유효기간 확인", ""],
            ["접수·처리", "협회 접수 → 시·도 보고\n처리 7일 내외", "협회 접수 → 시·도지사 처리\n(보완 통보 시 기한 내 보완)", "협회 접수 → 시·도지사\n처리기간 15일", ""],
        ],
    )
    y = d.bullets(y, [
        "전기·정보통신·소방 모두 기술인력은 상근 임원 또는 직원이어야 하며, 4대보험 가입(취득) 사실로 상근 여부를 확인합니다.",
        "전문건설업(건설산업기본법 제9조·시행령 제13조 별표 2): 시·도지사에 등록하며, 업종별 자본금·기술인력·사무실·장비 기준을 충족해야 합니다. 핵심 서류는 ① 건설업 등록신청서 ② 사업자등록증·법인등기사항전부증명서 ③ 자본금 확인서류(기업진단보고서·신용평가서 등) ④ 기술인력 보유현황과 자격·경력 증빙 ⑤ 기술인력 4대보험 가입 확인 ⑥ 사무실·장비·시설 증빙 ⑦ 건설공제조합 출자확인서입니다.",
    ], size=8.0)
    y -= 4

    # 핵심 서류 체크리스트 (신규등록 공통)
    y = d.section(y, "1", "신규등록 핵심 서류 체크리스트")
    y = d.table(
        y,
        widths=[24, 170, 150, 210, 34],
        header=["No", "서류", "발급·준비처", "확인 포인트", "확인"],
        size=7.6,
        check_col=4,
        rows=[
            ["1", "면허 등록신청서", "업종별 협회·시·도 서식", "업종·대표자·소재지·자본금을 등기·사업자등록증과 똑같이 기재", ""],
            ["2", "사업자등록증·법인등기사항전부증명서", "홈택스·법원 등기소", "업종에 해당 공사업이 반영되어 있는지 확인", ""],
            ["3", "기업진단보고서", "공인회계사·세무사·진단기관", "진단기준일과 발행일(제출일 전 30일 내)을 먼저 확인", ""],
            ["4", "자본금 확인서류", "공제조합·금융회사", "업종별 비율 이상, 법인 명의·납입 확인", ""],
            ["5", "기술인력 증빙", "자격증·경력수첩·4대보험", "상근 여부(4대보험 취득)와 중복 등록 여부 확인", ""],
            ["6", "사무실 증빙", "임대차계약서·등기부등본 등", "실제 사용 중이며 다른 사업자와 구분되는지 확인", ""],
            ["7", "변경·양도 관련 서류", "계약서·주총결의서·공고문", "해당 시(양도양수·분할합병·법인전환) 2쪽 체크리스트 참고", ""],
        ],
    )
    d.footer()

    # =================================================================================
    # PAGE 2 — 양도양수 · 분할합병 · 법인전환
    # =================================================================================
    y = d.new_page("2. 양도양수 · 분할합병 · 개인면허 법인전환")
    y = d.section(y, "2", "사유별 진단기준일 · 신고 기한 · 접수처", "신고 기한은 계약일(등기일)부터 30일입니다. 기한을 넘기면 과태료·제재 대상이 되므로 진단기준일부터 역산해 일정을 잡으세요.")
    y = d.table(
        y,
        widths=[96, 132, 104, 130, 140],
        header=["구분", "진단기준일 (기업진단)", "신고 기한", "접수처", "핵심 서류"],
        size=7.3,
        header_size=7.6,
        rows=[
            ["양도·양수", "양도·양수 계약일", "계약일부터\n30일 이내", "전기: 한국전기공사협회\n정보통신·소방: 시·도지사(협회 경유)", "양도·양수 계약서(법인은 주총결의서 포함), 신문 공고문 사본, 양도인 등록증·등록수첩 원본"],
            ["분할·분할합병", "분할등기일 ·\n분할합병등기일", "등기일부터\n30일 이내", "위와 동일 (업종별 각각 신고)", "분할계획서·분할합병계약서 사본, 주주총회 결의록, 신문 공고문"],
            ["법인합병", "법인합병 등기일", "등기일부터\n30일 이내", "위와 동일 (업종별 각각 신고)", "합병계약서 사본, 합병 공고문, 총회·창립총회 결의서 사본"],
            ["개인 → 법인 전환", "양도 계약일(포괄양도)\n또는 법인 설립등기일(신규등록)", "양도 계약일부터\n30일 이내", "업종별 접수처", "양도·양수 계약서, 법인 설립 등기, 공제조합 의견서(전기 출자 시), 신문 공고문"],
        ],
    )
    y -= 2
    y = d.section(y, "2", "공통 절차 체크리스트 — 양도양수 / 분할합병 / 개인→법인", None)
    y = d.table(
        y,
        widths=[24, 92, 380, 34],
        header=["No", "단계", "확인 사항", "확인"],
        size=7.6,
        check_col=3,
        rows=[
            ["1", "사전 검토", "양수인(법인)의 결격사유 없음 확인 · 등록기준 충족 가능성(자본금·기술자·사무실) 사전 점검", ""],
            ["2", "가결산·기업진단", "양도 계약일(또는 합병 등기일)을 진단기준일로 정하고 재무제표·증빙 제출. 진단보고서는 제출일 전 30일 내 발행분", ""],
            ["3", "보증·확인서", "양수인 명의 보증가능금액확인서 / 자본금확인서 발급. 양도인 출자분은 공제조합 의견서(전기) 준비", ""],
            ["4", "계약·공고", "양도·양수 계약서(포괄 양도), 법인은 주주총회 결의서, 양도·양수(합병) 신문 공고문 사본", ""],
            ["5", "진행 공사", "시공 중 공사는 발주자 서면 동의로 도급 승계 또는 계약 해지 확인. 하자담보 책임 승계 확인서", ""],
            ["6", "기술자·사무실", "기술인력의 법인 소속 전환(4대보험 취득) 시점을 양도일에 맞춤. 법인 명의의 사무실 계약서 준비", ""],
            ["7", "관할 신고", "업종별 신고서 제출 (전기·통신·소방은 접수처·서식이 각각 달라 한 번에 끝나지 않음)", ""],
            ["8", "수리·정리", "신고 수리 후 등록증·등록수첩 수령. 개인사업자 폐업신고, 잔여 계약·자산 이전 정리", ""],
        ],
    )
    y -= 2
    y = d.section(y, "2", "개인 → 법인 전환: ‘양도 방식’ vs ‘법인 신규등록’ (전기공사업 기준)", None)
    y = d.table(
        y,
        widths=[86, 250, 220],
        header=["비교 항목", "양도 방식 (개인 → 법인 포괄양도)", "법인 신규등록"],
        size=7.4,
        rows=[
            ["신고 기한", "양도·양수 계약일(분할은 등기일)부터 30일 이내", "기한 없음 (등록 전에는 공사 수주 불가)"],
            ["시공능력", "포괄 양도 + 개인이 면허를 양수한 지 3년 경과 시 시공능력 동일 인정", "새로 평가 — 실적·경영기간 0부터"],
            ["진행 중 공사", "발주자 동의로 도급 승계 또는 계약 해지 후 양도", "개인 명의 계약은 개인이 마무리"],
            ["공제조합", "양도인 출자분에 대한 조합 의견서 필요, 양수인 명의로 출자·확인서", "법인 명의로 새 출자·보증가능금액확인서"],
            ["추천 상황", "시공능력·실적을 쌓은 업체, 공공입찰 실적 유지가 중요할 때", "등록 초기라 실적이 거의 없고 개인 명의 잔여 공사가 없을 때"],
        ],
    )
    y = d.info_box(y, "놓치기 쉬운 두 가지", [
        "· 양도·양수 계약서에는 사업 양도가 ‘포괄 양도’라는 점(자산·계약·인력 승계)이 드러나야 합니다.",
        "· 정보통신은 경영기간·공사실적 합산(시행령 제27조), 소방은 지위승계 후 시공능력 별도 평가 여부를 확인하세요.",
    ], bg=GOLD_BG, ink=GOLD, accent=HexColor("#C9A227"))
    d.footer()

    # =================================================================================
    # PAGE 3 — 기업진단 + 상담 안내
    # =================================================================================
    y = d.new_page("3. 기업진단 · 제출 전 최종 확인")
    y = d.section(y, "3", "기업진단 체크리스트", "기업진단은 ‘진단기준일’이 전부입니다. 기준일을 잘못 잡으면 보고서를 새로 받아야 합니다.")
    y = d.table(
        y,
        widths=[24, 130, 342, 34],
        header=["No", "항목", "확인 내용", "확인"],
        size=7.6,
        check_col=3,
        rows=[
            ["1", "진단기준일 설정", "전기 30일 · 정보통신 45일 · 소방 90일 역산 / 양도·양수는 계약일, 분할합병은 등기일", ""],
            ["2", "진단보고서 발행일", "제출일 전 30일 이내 발행분인지 확인", ""],
            ["3", "재무제표·증빙", "재무상태표·손익계산서, 통장 거래내역, 등기사항증명서, 세금계산서·계약서 등 뒷받침 자료", ""],
            ["4", "자본금 산정", "법인은 납입자본금(실질 자본), 개인은 자산평가액. 업종별 최소 자본금 이상인지 확인", ""],
            ["5", "부채·우발채무", "차입금·보증채무·미지급금 등 부채가 자본금을 깎지 않는지 점검", ""],
            ["6", "기술인력", "자격증·경력수첩, 4대보험 취득 확인서. 상근 여부와 중복 등록 여부 확인", ""],
            ["7", "사무실·장비", "임대차계약서, 건축물대장·등기부등본, 업종별 장비·시설 증빙", ""],
            ["8", "보고서 제출", "원본·사본 수량과 제출처(협회·시·도) 확인 후 접수증 보관", ""],
        ],
    )
    y -= 2
    y = d.section(y, "3", "제출 전 최종 확인 5가지")
    y = d.bullets(y, [
        "모든 서류의 발급일이 유효기간(보통 신청일 전 30일) 안에 있는지 확인합니다.",
        "등기사항증명서·사업자등록증·신청서의 상호·대표자·주소·자본금이 한 글자도 다르지 않은지 대조합니다.",
        "법인은 주주총회 결의서·공고문, 개인은 인감·서명 날인 위치를 확인합니다.",
        "업종별 접수처와 서식이 다르므로 신고마다 접수증을 따로 챙겨 보관합니다.",
        "2026. 12. 19. 기준 법령·고시로 정리했으니, 제출 직전에 관할 기관 공고와 law.go.kr 최신 원문을 다시 확인합니다.",
    ], size=8.2)
    y -= 2
    y = d.info_box(y, "새빛컨설팅 — 면허 서류, 처음부터 끝까지 함께합니다", [
        "전기공사업 · 정보통신공사업 · 소방시설공사업 · 전문건설업 면허의 신규등록 · 양도양수 · 분할합병 · 개인면허 법인전환 · 기업진단 서류를 다룹니다. 설계업·감리업은 제외입니다.",
        "대표전화 02-858-0775  |  카카오톡 채널 ‘새빛컨설팅’ 상담: https://pf.kakao.com/_xgsHlX/chat",
        "새빛노트 블로그: https://saebitgrow.com — 건설업 면허·세금·지원금 실무 글을 정리해 두었습니다.",
    ], bg=SOFT, accent=CYAN)
    y = d.info_box(y, "참고 법령 (2026. 12. 19. 확인)", [
        "전기공사업법 시행령 제6조·제7조·별표 3, 시행규칙 제8조·제5조의2·제7조의2",
        "정보통신공사업법 시행령 제16조·제21조·제23조·별표 3, 정보통신공사업 기업진단요강",
        "소방시설공사업법 시행령 제2조·별표 1, 시행규칙 제5조~제7조, 소방시설공사업 기업진단 요령",
        "건설산업기본법 제9조·제49조, 시행령 제13조·제16조·별표 2, 건설업 관리규정",
    ], bg=LIGHT, accent=GRAY)
    d.footer()
    d.save()
    print("written", OUT, OUT.stat().st_size, "bytes,", d.page, "pages")


if __name__ == "__main__":
    build()
