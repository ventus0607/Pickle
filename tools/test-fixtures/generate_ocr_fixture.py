#!/usr/bin/env python3
"""v2.2.0 — OCR 표·그래프 복원 테스트용 합성 '사진' 픽스처를 만든다.

Run from the repository root:

    python3 tools/test-fixtures/generate_ocr_fixture.py

Writes into app/src/test/resources/:
  ocr-page-fixture.png        A4 비율(900x1273) 합성 문서 사진:
                              제목·본문 2줄 · 3열 4행 표(격자선 포함) · 막대+꺾은선 그래프 ·
                              가는 구분선 · 빨간 도장 · 작은 점 노이즈 · 꼬리말
  ocr-page-fixture.lines.txt  ML Kit가 돌려줬을 법한 OCR 줄/단어 좌표(픽셀):
                              left<TAB>top<TAB>right<TAB>bottom<TAB>text<TAB>word:l:t:r:b;...
                              (표는 칸마다 단어 상자, 그래프 제목은 그래프 영역 안의 글자 줄)

좌표는 이 스크립트가 실제로 그린 글자의 상자에서 뽑으므로 그림과 OCR 상자가 일치한다.
"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "app", "src", "test", "resources")

FONT_REGULAR = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"
FONT_FALLBACK = os.path.join(ROOT, "app", "src", "main", "res", "font", "pretendard_regular.ttf")

W, H = 900, 1273
PAPER = (247, 248, 250)
INK = (24, 30, 44)
GRID = (120, 128, 140)
BLUE = (46, 106, 200)
TEAL = (22, 150, 130)
RED = (200, 34, 46)


def font(size):
    path = FONT_REGULAR if os.path.exists(FONT_REGULAR) else FONT_FALLBACK
    return ImageFont.truetype(path, size)


def draw_text_line(draw, xy, text, size=22, fill=INK):
    f = font(size)
    x, y = xy
    draw.text((x, y), text, font=f, fill=fill)
    box = draw.textbbox((x, y), text, font=f)
    # PIL textbbox 는 실제 잉크 상자를 돌려준다.
    return box, text


def main():
    img = Image.new("RGB", (W, H), PAPER)
    px = img.load()
    # 종이 질감: 아주 옅은 세로 그라데이션 + 미세 잡티
    for y in range(H):
        shade = 250 - (y * 6 // H)
        for x in range(W):
            px[x, y] = (shade - 2, shade, min(255, shade + 2))
    draw = ImageDraw.Draw(img)

    lines = []  # (l, t, r, b, text, [(wtext, l, t, r, b), ...])

    def add_line(box, text, words=None):
        l, t, r, b = box
        if words is None:
            words = [(text, l, t, r, b)]
        lines.append((l, t, r, b, text, words))

    # 1) 제목 + 본문 2줄
    title_box, title = draw_text_line(draw, (70, 56), "2026년 전기공사업 일정 안내", 40)
    add_line(title_box, title)

    body1 = "아래 일정표와 공사 진행 현황 그래프를 확인하세요."
    body2 = "문의는 새빛컨설팅 02-858-0775로 주세요."
    add_line(draw_text_line(draw, (70, 150), body1, 22)[0], body1)
    add_line(draw_text_line(draw, (70, 188), body2, 22)[0], body2)

    # 2) 표: 3열 4행 (머리글은 조금 큰 글자)
    cols = [70, 350, 560, 830]
    row_tops = [270, 322, 380, 438, 496]
    table = [
        ("구분", "일정", "담당"),
        ("서류 준비", "2026-12-22", "대표자"),
        ("계약 체결", "2026-12-27", "양수인"),
        ("등기 이전", "2027-01-05", "법무사"),
    ]
    for ri in range(4):
        size = 27 if ri == 0 else 21
        for ci in range(3):
            cell = table[ri][ci]
            f = font(size)
            box = draw.textbbox((0, 0), cell, font=f)
            tw, th = box[2] - box[0], box[3] - box[1]
            cx = cols[ci] + 16
            cy = (row_tops[ri] + row_tops[ri + 1]) // 2 - th // 2 - box[1]
            draw.text((cx, cy), cell, font=f, fill=INK)
            wb = draw.textbbox((cx, cy), cell, font=f)
            # 표 칸마다 따로 OCR 줄이 온 경우처럼 넣는다(같은 Y, 다른 X).
            add_line(wb, cell, [(cell, wb[0], wb[1], wb[2], wb[3])])
        if ri == 0:
            # 머리글 첫 줄은 칸 단위 줄로 (다른 줄과 Y가 겹쳐도 한 행으로 묶이는지)
            pass
    # 표 격자선 (그림 검출에서 표 영역 때문에 걸러져야 한다)
    for x in cols:
        draw.line([(x, row_tops[0]), (x, row_tops[-1])], fill=GRID, width=2)
    for y in row_tops:
        draw.line([(cols[0], y), (cols[-1], y)], fill=GRID, width=2)

    # 3) 그래프 영역 (막대 + 꺾은선 + 축) — 약 x 110..760, y 560..870
    gx0, gy0, gx1, gy1 = 110, 560, 760, 870
    g_title = "월별 계약 건수"
    gt_box = draw_text_line(draw, (gx0 + 10, gy0 + 6), g_title, 24)[0]
    add_line(gt_box, g_title)  # 그래프 안의 글자 → 문단으로 따로 나오면 안 된다
    axis_l, axis_t, axis_b, axis_r = gx0 + 30, gy0 + 56, gy1 - 24, gx1 - 20
    draw.line([(axis_l, axis_t), (axis_l, axis_b)], fill=INK, width=3)
    draw.line([(axis_l, axis_b), (axis_r, axis_b)], fill=INK, width=3)
    bars = [110, 190, 150, 240, 210, 280]
    bw = 54
    for i, bh in enumerate(bars):
        bx = axis_l + 28 + i * 96
        color = BLUE if i % 2 == 0 else TEAL
        draw.rectangle([bx, axis_b - bh, bx + bw, axis_b], fill=color)
    pts = [(axis_l + 55 + i * 96, axis_b - bars[i] - 34) for i in range(len(bars))]
    draw.line(pts, fill=RED, width=4)
    for (x, y) in pts:
        draw.ellipse([x - 5, y - 5, x + 5, y + 5], fill=RED)

    # 4) 가는 구분선 (그림으로 잡히면 안 된다 — 높이가 너무 낮다)
    draw.line([(70, 940), (830, 940)], fill=(150, 156, 168), width=2)

    # 5) 빨간 도장 (오른쪽 아래, 원 + 안의 글자 대신 붉은 획)
    cx, cy, r = 690, 1080, 62
    for k in range(6):
        ang = (k * 60) * 3.14159 / 180.0
        pass
    draw.ellipse([cx - r, cy - r, cx + r, cy + r], outline=RED, width=7)
    draw.ellipse([cx - r + 14, cy - r + 14, cx + r - 14, cy + r - 14], outline=RED, width=3)
    draw.line([(cx - 30, cy - 12), (cx + 30, cy - 12)], fill=RED, width=8)
    draw.line([(cx - 22, cy + 6), (cx + 22, cy + 6)], fill=RED, width=8)
    draw.line([(cx - 10, cy + 22), (cx + 10, cy + 22)], fill=RED, width=8)

    # 6) 작은 점 노이즈 (검출되면 안 된다)
    for (nx, ny) in [(60, 700), (860, 600), (700, 700), (250, 980), (480, 1020)]:
        draw.ellipse([nx - 1, ny - 1, nx + 1, ny + 1], fill=(90, 90, 90))

    # 7) 꼬리말
    foot = "새빛컨설팅 · 02-858-0775"
    add_line(draw_text_line(draw, (70, 1200), foot, 20)[0], foot)

    png_path = os.path.join(OUT, "ocr-page-fixture.png")
    img.save(png_path, "PNG", optimize=True)

    txt_path = os.path.join(OUT, "ocr-page-fixture.lines.txt")
    with open(txt_path, "w", encoding="utf-8") as fp:
        for (l, t, r, b, text, words) in lines:
            assert "\t" not in text and ";" not in text and ":" not in text
            wstr = ";".join(f"{wt}:{wl}:{wtp}:{wr}:{wb}" for (wt, wl, wtp, wr, wb) in words)
            fp.write(f"{l}\t{t}\t{r}\t{b}\t{text}\t{wstr}\n")

    print("wrote", png_path, os.path.getsize(png_path), "bytes")
    print("wrote", txt_path, len(lines), "lines")


if __name__ == "__main__":
    main()
