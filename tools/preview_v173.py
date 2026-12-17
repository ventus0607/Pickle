#!/usr/bin/env python3
"""v1.7.3 화면 미리보기(설계 그림) 생성.

실제 앱 코드의 색·크기·간격 값(colors.xml, dp/sp)을 그대로 써서 그린 그림입니다.
폰 스크린샷이 아니라 배치를 보여 주기 위한 도해입니다.
"""
from PIL import Image, ImageDraw, ImageFont

S = 2.5  # 1dp = 2.5px  (360dp = 900px)
W = 900

PRIMARY = (11, 87, 208)
PRIMARY_DARK = (7, 62, 153)
PRIMARY_LIGHT = (220, 232, 255)
INK = (17, 17, 17)
INK_MUTED = (59, 63, 70)
BORDER = (200, 205, 213)
BORDER_LIGHT = (227, 231, 237)
SURFACE = (245, 247, 250)
WHITE = (255, 255, 255)
LINK_BG = (232, 240, 254)

REG = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"


def font(sp, bold=False):
    f = ImageFont.truetype(REG, int(sp * S))
    return f


def dp(v):
    return int(v * S)


def text(d, xy, s, sp, fill, bold=False, anchor="la"):
    f = font(sp, bold)
    d.text(xy, s, font=f, fill=fill, anchor=anchor,
           stroke_width=1 if bold else 0, stroke_fill=fill)


def wrap(d, s, sp, max_w, bold=False):
    """글자 폭을 재어 max_w 안에서 줄바꿈한 줄 목록을 돌려준다."""
    f = font(sp)
    lines, cur = [], ""
    for ch in s:
        trial = cur + ch
        extra = 2 if bold else 0
        if d.textlength(trial, font=f) + extra > max_w and cur:
            lines.append(cur)
            cur = ch.strip()
        else:
            cur = trial
    if cur:
        lines.append(cur)
    return lines


def rrect(d, box, r, fill=None, outline=None, width=1):
    d.rounded_rectangle(box, radius=r, fill=fill, outline=outline, width=width)


def magnify_icon(d, cx, cy, r, color, width=3):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=color, width=width)
    h = r * 0.75
    d.line([cx + r * 0.72, cy + r * 0.72, cx + r * 0.72 + h, cy + r * 0.72 + h],
           fill=color, width=width)


def link_icon(d, cx, cy, size, color, width=3):
    """사슬(링크) 아이콘 — 고리 두 개가 살짝 엇갈려 이어진 모양."""
    for dx, dy in ((-size * 0.30, size * 0.14), (size * 0.30, -size * 0.14)):
        rrect(d, [cx + dx - size * 0.32, cy + dy - size * 0.20,
                  cx + dx + size * 0.32, cy + dy + size * 0.20],
              size * 0.20, outline=color, width=width)


def photographed_page(d, box, zoomed=False):
    """사진으로 찍은 서류 한 장 (흰 종이 + 글줄)."""
    x0, y0, x1, y1 = box
    d.rectangle(box, fill=(238, 240, 243))
    pad = int((x1 - x0) * 0.10)
    page = [x0 + pad, y0 + int(pad * 0.5), x1 - pad, y1 - int(pad * 0.5)]
    d.rectangle([page[0] + 4, page[1] + 6, page[2] + 4, page[3] + 6], fill=(214, 217, 222))
    d.rectangle(page, fill=WHITE)
    inner = page[0] + int(pad * 0.7)
    right = page[2] - int(pad * 0.7)
    y = page[1] + int(pad * 0.9)
    line_h = max(6, int((page[3] - page[1]) * 0.045))
    gap = max(8, int(line_h * 1.8))
    limit = page[3] - gap

    def fits(n=1):
        return y + line_h * n <= limit

    if fits(2):
        d.rectangle([inner, y, inner + int((right - inner) * 0.55), y + line_h * 2],
                    fill=(120, 124, 130))
        y += line_h * 2 + gap
    for frac in ([0.92, 0.86, 0.95, 0.7, 0.88, 0.6, 0.9, 0.75] if not zoomed
                 else [0.92, 0.88, 0.95, 0.9, 0.86, 0.94, 0.89, 0.92, 0.9]):
        if not fits():
            break
        d.rounded_rectangle([inner, y, inner + int((right - inner) * frac), y + line_h],
                            radius=line_h // 2, fill=(176, 181, 188))
        y += gap
    # 인쇄된 링크 한 줄 (파란 밑줄)
    if fits():
        d.rounded_rectangle([inner, y, inner + int((right - inner) * 0.62), y + line_h],
                            radius=line_h // 2, fill=(172, 197, 240))
        y += gap
    if fits():
        d.rounded_rectangle([inner, y, inner + int((right - inner) * 0.5), y + line_h],
                            radius=line_h // 2, fill=(176, 181, 188))


def section_label(d, y, num, title, note):
    text(d, (30, y), f"{num}  {title}", 15, INK, bold=True)
    text(d, (30, y + 44), note, 11.5, INK_MUTED)
    return y + 44 + 34


# ---------------------------------------------------------------------------------------------
# 1. 사진 순서 · 회전 화면 (각 사진 오른쪽 위 돋보기)
# ---------------------------------------------------------------------------------------------
def photo_order_screen() -> Image.Image:
    H = dp(56) + dp(96) + dp(310) + dp(30) + dp(96)
    img = Image.new("RGB", (W, H), WHITE)
    d = ImageDraw.Draw(img)
    y = 0

    # 상단 바
    d.rectangle([0, y, W, y + dp(56)], fill=PRIMARY_DARK)
    back = [dp(8), y + dp(6), dp(8) + dp(112), y + dp(56) - dp(6)]
    rrect(d, back, dp(14), fill=PRIMARY)
    text(d, (back[0] + dp(14), back[1] + dp(12)), "← 돌아가기", 12, WHITE, bold=True)
    text(d, (back[2] + dp(10), y + dp(16)), "사진 순서 · 회전", 14, WHITE, bold=True)
    y += dp(56)

    # 안내
    d.rectangle([0, y, W, y + dp(96)], fill=SURFACE)
    text(d, (dp(16), y + dp(8)), "사진이 PDF에 들어가는 순서예요. 위·아래로 순서를 바꾸고,", 11, INK_MUTED)
    text(d, (dp(16), y + dp(38)), "90° 회전을 눌러 사진을 돌려 보세요. 한 장이 A4 한 쪽에 들어갑니다.", 11, INK_MUTED)
    text(d, (dp(16), y + dp(70)), "사진 오른쪽 위 돋보기를 누르면 서류 글씨를 크게 확인할 수 있어요.", 11, PRIMARY, bold=True)
    y += dp(96) + dp(12)

    # 카드
    card = [dp(12), y, W - dp(12), y + dp(290)]
    rrect(d, card, dp(14), fill=WHITE, outline=BORDER, width=2)
    text(d, (card[0] + dp(12), card[1] + dp(10)), "1", 16, PRIMARY, bold=True)
    text(d, (card[0] + dp(13) + dp(24), card[1] + dp(16)), "사진 1", 11, INK_MUTED)

    photo = [card[0] + dp(12), card[1] + dp(52), card[2] - dp(12), card[1] + dp(232)]
    photographed_page(d, photo)

    # 돋보기 버튼 (오른쪽 위)
    m = dp(46)
    mb = [photo[2] - dp(6) - m, photo[1] + dp(6), photo[2] - dp(6), photo[1] + dp(6) + m]
    d.ellipse([mb[0] + 3, mb[1] + 4, mb[2] + 3, mb[3] + 4], fill=(214, 217, 222))
    d.ellipse(mb, fill=(250, 250, 250), outline=BORDER, width=2)
    magnify_icon(d, (mb[0] + mb[2]) / 2, (mb[1] + mb[3]) / 2 - dp(1), dp(9), PRIMARY, width=4)
    text(d, (mb[0] - dp(8), mb[1] + dp(12)), "돋보기", 10, PRIMARY, bold=True, anchor="ra")

    # 카드 버튼 4개
    by = photo[3] + dp(8)
    bw = (card[2] - card[0] - dp(24) - dp(12)) / 4
    for i, label in enumerate(["위로", "아래로", "90° 회전", "빼기"]):
        bx = card[0] + dp(12) + i * (bw + dp(4))
        bg = (253, 231, 231) if label == "빼기" else PRIMARY_LIGHT
        fg = (179, 38, 30) if label == "빼기" else PRIMARY
        rrect(d, [bx, by, bx + bw, by + dp(48)], dp(10), fill=bg)
        if label == "위로":
            rrect(d, [bx, by, bx + bw, by + dp(48)], dp(10), fill=(252, 252, 252))
        color = (185, 198, 220) if label == "위로" else fg
        text(d, (bx + bw / 2, by + dp(15)), label, 10.5, color, bold=True, anchor="ma")
    y = card[3] + dp(14)
    text(d, (W / 2, y), "사진 1장 · 한 장씩 A4 한 쪽에 담겨요", 10.5, INK_MUTED, anchor="ma")
    y += dp(30)

    # PDF 만들기
    rrect(d, [dp(10), y, W - dp(10), y + dp(62)], dp(16), fill=PRIMARY)
    text(d, (W / 2, y + dp(19)), "PDF 만들기 (1장)", 16, WHITE, bold=True, anchor="ma")
    return img


# ---------------------------------------------------------------------------------------------
# 2. 돋보기 → 전체 화면 확대
# ---------------------------------------------------------------------------------------------
def magnify_screen() -> Image.Image:
    H = dp(380)
    img = Image.new("RGB", (W, H), (0, 0, 0))
    d = ImageDraw.Draw(img)

    d.rectangle([0, 0, W, dp(46)], fill=(40, 40, 40))
    text(d, (dp(16), dp(13)), "사진 1 · 두 손가락으로 벌려 크게 보세요", 11, WHITE)

    page = [dp(64), dp(56), W - dp(64), H - dp(96)]
    photographed_page(d, page, zoomed=True)
    # 확대되어 화면을 가득 채운 모습: 위아래를 잘라 낸 느낌의 테두리 강조
    d.rectangle([page[0], page[1], page[2], page[3]], outline=(120, 120, 120), width=2)

    text(d, (W / 2, H - dp(96)), "두 손가락으로 확대(최대 6배) · 끌어서 이동 · 두 번 눌러 확대/원래대로",
         10, (225, 225, 225), anchor="ma")

    bb = [W / 2 - dp(60), H - dp(62), W / 2 + dp(60), H - dp(14)]
    rrect(d, bb, dp(14), fill=PRIMARY)
    text(d, (W / 2, bb[1] + dp(15)), "닫기", 13, WHITE, bold=True, anchor="ma")
    return img


# ---------------------------------------------------------------------------------------------
# 3. 문서 화면 — 사진 속 링크 보기 + 링크 목록 창
# ---------------------------------------------------------------------------------------------
def links_screen() -> Image.Image:
    H = dp(262)
    img = Image.new("RGB", (W, H), WHITE)
    d = ImageDraw.Draw(img)

    # 문서 한 쪽 아래쪽 + 그 아래 작은 버튼
    photographed_page(d, [0, 0, W, dp(150)])
    bw, bh = dp(128), dp(44)
    bx, by = dp(40), dp(162)
    rrect(d, [bx, by, bx + bw, by + bh], dp(20), fill=PRIMARY_LIGHT)
    link_icon(d, bx + dp(24), by + bh / 2, dp(16), PRIMARY, width=3)
    text(d, (bx + dp(42), by + dp(13)), "사진 속 링크 보기", 10.5, PRIMARY, bold=True)
    return img


def link_dialog() -> Image.Image:
    H = dp(212)
    img = Image.new("RGB", (W, H), (58, 58, 58))
    d = ImageDraw.Draw(img)

    dlg = [dp(18), dp(14), W - dp(18), H - dp(14)]
    d.rectangle([dlg[0] + 5, dlg[1] + 7, dlg[2] + 5, dlg[3] + 7], fill=(38, 38, 38))
    rrect(d, dlg, dp(16), fill=WHITE)
    text(d, (dlg[0] + dp(20), dlg[1] + dp(14)), "사진 속 링크 2개", 14, INK, bold=True)
    text(d, (dlg[0] + dp(20), dlg[1] + dp(42)), "링크를 누르면 브라우저에서 열려요.", 10, INK_MUTED)

    rows = [
        ("saebitgrow.com/소방시설공사업-법인전환", "https://saebitgrow.com/소방시설공사업-법인전환"),
        ("pf.kakao.com/_xgsHlX", "https://pf.kakao.com/_xgsHlX"),
    ]
    ry = dlg[1] + dp(70)
    for i, (title, url) in enumerate(rows):
        if i:
            d.line([dlg[0] + dp(20), ry, dlg[2] - dp(20), ry], fill=BORDER_LIGHT, width=2)
        text(d, (dlg[0] + dp(20), ry + dp(10)), title, 11.5, PRIMARY, bold=True)
        text(d, (dlg[0] + dp(20), ry + dp(32)), url, 9, INK_MUTED)
        ry += dp(52)

    text(d, (dlg[2] - dp(24), dlg[3] - dp(34)), "닫기", 11, PRIMARY, bold=True, anchor="ra")
    return img


def main():
    blocks = []

    head = Image.new("RGB", (W, 200), WHITE)
    hd = ImageDraw.Draw(head)
    text(hd, (30, 24), "새빛 뷰어 v1.7.3 — 화면 배치 미리보기", 17, INK, bold=True)
    y = 90
    for line in wrap(hd, "사진마다 오른쪽 위 돋보기로 전체 화면 확인 · 링크는 작은 ‘사진 속 링크 보기’ 버튼 하나로 목록에서 열기", 10.5, W - 60):
        text(hd, (30, y), line, 10.5, INK_MUTED)
        y += 30
    text(hd, (30, y + 8), "실제 앱 화면을 코드 값(색·크기·간격)대로 그린 설계 그림입니다.", 10, INK_MUTED)
    blocks.append(head)

    def labeled(num, title, note, maker):
        probe = ImageDraw.Draw(Image.new("RGB", (10, 10)))
        lines = wrap(probe, note, 10.5, W - 60)
        h = 58 + 28 * len(lines) + 10
        label = Image.new("RGB", (W, h), WHITE)
        ld = ImageDraw.Draw(label)
        text(ld, (30, 12), f"{num}  {title}", 15, INK, bold=True)
        yy = 60
        for line in lines:
            text(ld, (30, yy), line, 10.5, INK_MUTED)
            yy += 28
        blocks.append(label)
        blocks.append(maker())

    labeled("①", "사진 순서 · 회전 화면",
            "사진마다 오른쪽 위 모서리에 돋보기 버튼(46dp). 아래 썸네일과 위로/아래로 · 90° 회전 · 빼기 버튼은 그대로 둡니다.",
            photo_order_screen)
    labeled("②", "돋보기를 누르면 — 전체 화면",
            "고른 90° 회전 그대로 열리고, 두 손가락으로 최대 6배 확대·끌어 이동·두 번 눌러 확대/원래대로. 위에 안내, 아래 닫기 버튼.",
            magnify_screen)
    labeled("③", "문서 안 — 사진 속 링크 보기",
            "옛 ‘이 쪽의 링크를 누르면 열려요’ 제목과 링크마다의 큰 버튼 대신, 쪽 아래에 작은 버튼 하나만 놓습니다.",
            links_screen)
    labeled("④", "그 버튼을 누르면 — 링크 목록",
            "그 쪽에서 찾은 링크가 모두 목록으로(1개면 1개, 여러 개면 전부). 줄을 누르면 브라우저에서 바로 열립니다.",
            link_dialog)

    footer = Image.new("RGB", (W, 90), WHITE)
    fd = ImageDraw.Draw(footer)
    text(fd, (30, 26), "배포 SaebitViewer-v1.7.3.apk · 단위 테스트 136개 통과 · 서명 키 고정(덮어쓰기 설치)", 9, INK_MUTED)
    blocks.append(footer)

    total_h = sum(b.size[1] for b in blocks) + 20 * len(blocks)
    out = Image.new("RGB", (W, total_h), WHITE)
    yy = 0
    for b in blocks:
        out.paste(b, (0, yy))
        yy += b.size[1] + 20
    out.save("/workspace/downloads/새빛뷰어-v1.7.3-미리보기.png")
    print("saved", out.size)


if __name__ == "__main__":
    main()
