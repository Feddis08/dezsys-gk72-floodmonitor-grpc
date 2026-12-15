#!/usr/bin/env python3
"""Render docs/CHEATSHEET.md to docs/CHEATSHEET.pdf (simple reportlab renderer)."""
from html import escape
from pathlib import Path
import re

from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import Paragraph, Preformatted, SimpleDocTemplate, Spacer, Table, TableStyle

ROOT = Path(__file__).resolve().parents[1]
pdfmetrics.registerFont(TTFont("DejaVu", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"))
pdfmetrics.registerFont(TTFont("DejaVuBold", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"))
pdfmetrics.registerFont(TTFont("DejaVuMono", "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"))

styles = getSampleStyleSheet()
for name in ["Normal", "Heading1", "Heading2", "Heading3"]:
    styles[name].fontName = "DejaVuBold" if name.startswith("Heading") else "DejaVu"
styles["Normal"].fontSize = 9
styles["Normal"].leading = 13
styles["Normal"].spaceAfter = 6
styles["Heading1"].fontSize = 16
styles["Heading2"].fontSize = 12
styles["Heading2"].leading = 16
styles["Heading2"].spaceBefore = 10
code_style = ParagraphStyle("Code", fontName="DejaVuMono", fontSize=6.8, leading=9.5, spaceAfter=8)
cell_style = ParagraphStyle("Cell", parent=styles["Normal"], fontSize=8, leading=11, spaceAfter=0)


def inline(text: str) -> str:
    text = escape(text)
    text = re.sub(r"\[([^\]]+)\]\((https?://[^)]+)\)", r'<a href="\2" color="#174d86">\1</a>', text)
    text = re.sub(r"`([^`]+)`", r'<font name="DejaVuMono">\1</font>', text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", text)
    return text


def main() -> None:
    story = []
    lines = (ROOT / "docs/CHEATSHEET.md").read_text(encoding="utf-8").splitlines()
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("```"):
            buffer = []
            i += 1
            while i < len(lines) and not lines[i].startswith("```"):
                buffer.append(lines[i])
                i += 1
            story.append(Preformatted("\n".join(buffer), code_style, maxLineLength=108))
        elif line.startswith("|"):
            rows = []
            while i < len(lines) and lines[i].startswith("|"):
                values = [value.strip() for value in lines[i].strip("|").split("|")]
                if not all(re.fullmatch(r"[-: ]+", value) for value in values):
                    rows.append([Paragraph(inline(value), cell_style) for value in values])
                i += 1
            if rows:
                columns = max(len(row) for row in rows)
                width = 511 / columns
                table = Table(rows, colWidths=[width] * columns, repeatRows=1, hAlign="LEFT")
                table.setStyle(TableStyle([
                    ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#eeeeee")),
                    ("VALIGN", (0, 0), (-1, -1), "TOP"),
                    ("LINEBELOW", (0, 0), (-1, 0), 0.5, colors.grey),
                    ("BOTTOMPADDING", (0, 0), (-1, -1), 5),
                    ("TOPPADDING", (0, 0), (-1, -1), 5),
                ]))
                story.extend([table, Spacer(1, 8)])
            continue
        elif line.startswith("# "):
            story.append(Paragraph(inline(line[2:]), styles["Heading1"]))
        elif line.startswith("## "):
            story.append(Paragraph(inline(line[3:]), styles["Heading2"]))
        elif line.startswith("- "):
            story.append(Paragraph(inline(line[2:]), styles["Normal"], bulletText="•"))
        elif line.strip():
            paragraph = [line]
            i += 1
            while i < len(lines) and lines[i].strip() and not lines[i].startswith(("#", "```", "|", "- ")):
                paragraph.append(lines[i])
                i += 1
            story.append(Paragraph(inline(" ".join(paragraph)), styles["Normal"]))
            continue
        i += 1

    def footer(canvas, doc):
        canvas.setFont("DejaVu", 8)
        canvas.drawRightString(A4[0] - 42, 25, str(doc.page))

    doc = SimpleDocTemplate(
        str(ROOT / "docs/CHEATSHEET.pdf"), pagesize=A4,
        rightMargin=42, leftMargin=42, topMargin=35, bottomMargin=40,
        title="GK7.2 – gRPC Framework", author="")
    doc.build(story, onFirstPage=footer, onLaterPages=footer)
    print(ROOT / "docs/CHEATSHEET.pdf")


if __name__ == "__main__":
    main()
