#!/usr/bin/env python3
"""Builds the binary test fixtures used by the v1.6 unit tests.

Run from the repository root:

    python3 tools/test-fixtures/generate.py

Writes into app/src/test/resources/:
  sample-sheet.xlsx   Excel 2007 workbook (openpyxl): merged title, date / currency / percent
                      formats, column widths, second sheet
  sample-old.xls      Excel 97 (xlwt): Korean text, number format, date format, merged cells
  sample-word.docx    Word (python-docx): headings, styled runs, lists, merged table, image
  sample-utf8.txt     UTF-8 Korean text
  sample-euckr.txt    Same text saved as CP949 / EUC-KR
  sample-quoted.csv   RFC4180 CSV with quotes, commas and an embedded newline
  sample-tab.tsv      CP949 tab separated table
  sample-korean.zip   ZIP whose Korean entry names are CP949 bytes with no UTF-8 flag
                      (Windows Explorer style), one stored and one deflated entry
  encrypted.pdf       Password protected PDF (user password 1234)
  plain.pdf           Unprotected PDF
  sample-korean.pdf   Two-page Korean PDF with "담양군 담양읍 무정로 251-38" (v1.7 PDF
                      search highlight / text selection layer); embedded font is subset
                      with fontTools so the file stays small and PDFBox maps every glyph
"""

import datetime
import os
import struct
import zlib

import openpyxl
import xlsxwriter
from openpyxl.styles import Alignment, Font, PatternFill
import xlwt
from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.shared import Pt, RGBColor
from PIL import Image
import fitz  # PyMuPDF

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "app", "src", "test", "resources")


def sample_xlsx(path):
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "매출내역"
    ws.merge_cells("A1:E1")
    ws["A1"] = "2026년 12월 매출 정리"
    ws["A1"].font = Font(bold=True, size=14)
    ws["A1"].alignment = Alignment(horizontal="center")
    headers = ["날짜", "품목", "수량", "단가", "금액"]
    for col, name in enumerate(headers, start=1):
        cell = ws.cell(row=2, column=col, value=name)
        cell.font = Font(bold=True)
        cell.fill = PatternFill("solid", fgColor="FFD9E1F2")
    rows = [
        (datetime.date(2026, 12, 1), "A4 용지", 12, 3500, 42000),
        (datetime.date(2026, 12, 2), "토너 카트리지", 3, 89000, 267000),
        (datetime.date(2026, 12, 5), "정부지원금 신청 대행", 1, 1250000, 1250000),
    ]
    for row_index, (day, item, qty, price, total) in enumerate(rows, start=3):
        ws.cell(row=row_index, column=1, value=day).number_format = "yyyy-mm-dd"
        ws.cell(row=row_index, column=2, value=item)
        ws.cell(row=row_index, column=3, value=qty).number_format = "0"
        ws.cell(row=row_index, column=4, value=price).number_format = '#,##0"원"'
        ws.cell(row=row_index, column=5, value=total).number_format = '#,##0"원"'
    ws.column_dimensions["A"].width = 13
    ws.column_dimensions["B"].width = 26
    for col in "CDE":
        ws.column_dimensions[col].width = 14

    ws2 = wb.create_sheet("달성률")
    ws2["A1"] = "항목"
    ws2["B1"] = "달성률"
    ws2["A1"].font = Font(bold=True)
    ws2["B1"].font = Font(bold=True)
    ws2["A2"] = "목표 매출"
    ws2["B2"] = 0.856
    ws2["B2"].number_format = "0.0%"
    ws2["A3"] = "신규 거래처"
    ws2["B3"] = 12.5
    ws2["B3"].number_format = "#,##0.00"
    wb.save(path)


def sample_xls(path):
    wb = xlwt.Workbook(encoding="utf-8")
    ws = wb.add_sheet("거래처")
    title_style = xlwt.easyxf("font: bold on, height 280; align: horiz center")
    header_style = xlwt.easyxf("font: bold on; pattern: pattern solid, fore_colour ice_blue")
    money_style = xlwt.easyxf(num_format_str="#,##0")
    date_style = xlwt.easyxf(num_format_str="YYYY-MM-DD")
    ws.write_merge(0, 0, 0, 3, "2026년 거래처 현황", title_style)
    for col, name in enumerate(["거래처", "계약일", "계약금", "담당"]):
        ws.write(1, col, name, header_style)
    rows = [
        ("새빛전기", datetime.date(2026, 3, 4), 12500000, "김수용"),
        ("태양M&A", datetime.date(2026, 5, 21), 3800000, "박정우"),
        ("금강엔이에스", datetime.date(2026, 11, 2), 760000, "이서연"),
    ]
    for i, (name, day, amount, owner) in enumerate(rows, start=2):
        ws.write(i, 0, name)
        ws.write(i, 1, day, date_style)
        ws.write(i, 2, amount, money_style)
        ws.write(i, 3, owner)
    ws.write(5, 0, "합계", header_style)
    ws.write(5, 2, 17060000, money_style)

    ws2 = wb.add_sheet("달성률")
    percent_style = xlwt.easyxf(num_format_str="0.0%")
    ws2.write(0, 0, "목표")
    ws2.write(0, 1, 0.856, percent_style)
    ws2.write(1, 0, "실적")
    ws2.write(1, 1, 0.932, percent_style)
    wb.save(path)


def sample_docx(path, image_path):
    doc = Document()
    doc.add_heading("매출 보고서", level=1)
    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    run = p.add_run("2026년 12월 ")
    run.bold = True
    run.font.size = Pt(12)
    run2 = p.add_run("새빛컨설팅")
    run2.font.color.rgb = RGBColor(0x0B, 0x57, 0xD0)
    run2.italic = True
    doc.add_heading("1. 요약", level=2)
    doc.add_paragraph("이번 달 매출은 지난달보다 18% 늘었습니다.", style="List Bullet")
    doc.add_paragraph("신규 거래처 3곳과 계약했습니다.", style="List Bullet")
    doc.add_paragraph("첫 번째 확인 항목", style="List Number")
    doc.add_paragraph("두 번째 확인 항목", style="List Number")

    table = doc.add_table(rows=3, cols=3)
    table.style = "Table Grid"
    header = ["항목", "금액", "비고"]
    for i, text in enumerate(header):
        table.cell(0, i).text = text
    table.cell(1, 0).text = "전기공사업 등록"
    table.cell(1, 1).text = "1,250,000원"
    table.cell(2, 0).text = "합계"
    merged = table.cell(2, 1).merge(table.cell(2, 2))
    merged.text = "1,250,000원"

    doc.add_picture(image_path, width=Pt(120))
    doc.save(path)


def make_image(path):
    Image.new("RGB", (120, 60), (11, 87, 208)).save(path)


def write_text(path, text, encoding):
    with open(path, "wb") as f:
        f.write(text.encode(encoding))


def legacy_zip(path, entries):
    """ZIP with legacy (non-UTF-8 flagged) Korean names, like Windows Explorer makes them."""
    local = b""
    central = b""
    offset = 0
    for raw_name, data, store in entries:
        crc = zlib.crc32(data) & 0xFFFFFFFF
        if store:
            payload = data
            method = 0
        else:
            compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
            payload = compressor.compress(data) + compressor.flush()
            method = 8
        local_header = struct.pack(
            "<IHHHHHIIIHH", 0x04034B50, 20, 0, method, 0, 0x21, crc,
            len(payload), len(data), len(raw_name), 0,
        )
        local += local_header + raw_name + payload
        central_header = struct.pack(
            "<IHHHHHHIIIHHHHHII", 0x02014B50, 20, 20, 0, method, 0, 0x21, crc,
            len(payload), len(data), len(raw_name), 0, 0, 0, 0, 0, offset,
        )
        central += central_header + raw_name
        offset += len(local_header) + len(raw_name) + len(payload)
    eocd = struct.pack(
        "<IHHHHIIH", 0x06054B50, 0, 0, len(entries), len(entries), len(central), len(local), 0
    )
    with open(path, "wb") as f:
        f.write(local + central + eocd)


def sample_pdfs(plain_path, encrypted_path):
    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((72, 100), "Saebit Viewer password test", fontsize=18)
    doc.save(plain_path)
    doc.close()

    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((72, 100), "Locked contract 2026", fontsize=18)
    doc.save(
        encrypted_path,
        encryption=fitz.PDF_ENCRYPT_AES_256,
        owner_pw="owner-2026",
        user_pw="1234",
    )
    doc.close()


def sample_shared_strings_xlsx(path):
    """Excel-saved layout: strings live in xl/sharedStrings.xml, formulas cache their value."""
    wb = xlsxwriter.Workbook(path)
    ws = wb.add_worksheet("정산")
    bold = wb.add_format({"bold": True, "bg_color": "#DDEBF7"})
    money = wb.add_format({"num_format": '#,##0"원"'})
    date_fmt = wb.add_format({"num_format": "yyyy-mm-dd"})
    ws.merge_range(0, 0, 0, 3, "2026년 정산 내역", bold)
    for col, name in enumerate(["성명", "정산일", "금액", "비고"]):
        ws.write(1, col, name, bold)
    rows = [
        ("홍길동", datetime.date(2026, 12, 3), 1250000, "1차"),
        ("김수용", datetime.date(2026, 12, 9), 380000, "2차"),
    ]
    for i, (name, day, amount, note) in enumerate(rows, start=2):
        ws.write_string(i, 0, name)
        ws.write_datetime(i, 1, datetime.datetime(day.year, day.month, day.day), date_fmt)
        ws.write_number(i, 2, amount, money)
        ws.write_string(i, 3, note)
    ws.write(4, 0, "합계", bold)
    ws.write_formula(4, 2, "=SUM(C3:C4)", money, 1630000)
    wb.close()


def sample_korean_pdf(path):
    """v1.7: real Korean PDF with embedded (subset) Noto Sans CJK KR text.

    Mirrors the document from the user's report: page 2 has the site address line
    "현장소재지 : 담양군 담양읍 무정로 251-38".
    """
    font_candidates = [
        "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf",
        "/usr/share/fonts/opentype/noto/NotoSansCJKkr-Regular.otf",
    ]
    source_font = next((f for f in font_candidates if os.path.exists(f)), None)
    if source_font is None:
        print("skip sample-korean.pdf: no Korean font found")
        return

    lines1 = [
        "재직증명서",
        "성명: 서남규",
        "주소: 담양군 담양읍 무정로 251-38",
        "위 사람은 당 사업장에 재직 중임을 증명합니다.",
    ]
    lines2 = [
        "공사명: 11여단 더 좋은 병영식당 소방공사(기타-6-소방)",
        "발주처: 육군 특수전사령부",
        "공사기간:2026-10-14 ~ 2027-04-11",
        "현장소재지 : 담양군 담양읍 무정로 251-38",
    ]
    # Embed only the glyphs used here: PyMuPDF's own subset_fonts() dropped a few
    # Korean glyph mappings for PDFBox, so subset with fontTools first.
    from fontTools import subset

    chars = "".join(lines1 + lines2) + " ().:~-"
    tmp_font = path + ".subset.ttf"
    opts = subset.Options()
    opts.layout_features = ["*"]
    opts.name_IDs = ["*"]
    opts.notdef_outline = True
    opts.recalc_bounds = True
    opts.drop_tables += ["DSIG"]
    font = subset.load_font(source_font, opts)
    subsetter = subset.Subsetter(options=opts)
    subsetter.populate(text=chars)
    subsetter.subset(font)
    subset.save_font(font, tmp_font, opts)
    font.close()
    try:
        doc = fitz.open()
        p1 = doc.new_page(width=595, height=842)
        p1.insert_text((72, 90), lines1[0], fontname="noto", fontfile=tmp_font, fontsize=22)
        p1.insert_text((72, 140), lines1[1], fontname="noto", fontfile=tmp_font, fontsize=12)
        p1.insert_text((72, 170), lines1[2], fontname="noto", fontfile=tmp_font, fontsize=12)
        p1.insert_text((72, 200), lines1[3], fontname="noto", fontfile=tmp_font, fontsize=12)
        p2 = doc.new_page(width=595, height=842)
        p2.insert_text((72, 300), lines2[0], fontname="noto", fontfile=tmp_font, fontsize=11)
        p2.insert_text((72, 330), lines2[1], fontname="noto", fontfile=tmp_font, fontsize=11)
        p2.insert_text((72, 360), lines2[2], fontname="noto", fontfile=tmp_font, fontsize=11)
        p2.insert_text((72, 390), lines2[3], fontname="noto", fontfile=tmp_font, fontsize=11)
        doc.save(path, garbage=4, deflate=True, clean=True)
        doc.close()
    finally:
        if os.path.exists(tmp_font):
            os.remove(tmp_font)


def main():
    os.makedirs(OUT, exist_ok=True)
    sample_xlsx(os.path.join(OUT, "sample-sheet.xlsx"))
    sample_shared_strings_xlsx(os.path.join(OUT, "sample-excel-saved.xlsx"))
    sample_xls(os.path.join(OUT, "sample-old.xls"))
    image_path = os.path.join(OUT, "..", "tmp-docx-image.png")
    image_path = os.path.abspath(image_path)
    make_image(image_path)
    sample_docx(os.path.join(OUT, "sample-word.docx"), image_path)
    os.remove(image_path)

    korean = "안녕하세요.\n새빛 뷰어 v1.6 텍스트 테스트입니다.\n  들여쓰기와 빈 줄도 그대로 보여야 합니다.\n\n감사합니다."
    write_text(os.path.join(OUT, "sample-utf8.txt"), korean, "utf-8")
    write_text(os.path.join(OUT, "sample-euckr.txt"), korean, "cp949")

    csv_text = '이름,금액,비고\n"김수용","1,250,000","대표 ""새빛"""\n"이서연","380,000","줄바꿈\n포함"\n'
    write_text(os.path.join(OUT, "sample-quoted.csv"), csv_text, "utf-8")
    tsv_text = "항목\t값\n전기공사업\t등록 완료\n정보통신공사업\t검토 중\n"
    write_text(os.path.join(OUT, "sample-tab.tsv"), tsv_text, "cp949")

    inner_hwp = "HWP Document File".encode("ascii") + b"\x00" * 64
    inner_png = b"\x89PNG\r\n\x1a\n" + b"\x00" * 32
    legacy_zip(
        os.path.join(OUT, "sample-korean.zip"),
        [
            ("보고서/계약서.hwp".encode("cp949"), inner_hwp, True),
            ("사진.png".encode("cp949"), inner_png, False),
            ("readme.txt".encode("ascii"), "메모".encode("utf-8"), True),
        ],
    )

    sample_pdfs(
        os.path.join(OUT, "plain.pdf"),
        os.path.join(OUT, "encrypted.pdf"),
    )
    sample_korean_pdf(os.path.join(OUT, "sample-korean.pdf"))
    print("fixtures written to", OUT)


if __name__ == "__main__":
    main()
