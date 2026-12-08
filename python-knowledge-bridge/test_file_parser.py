import io
import unittest
from pathlib import Path
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, str(Path(__file__).resolve().parent))
from file_parser import MAX_EXTRACTED_CHARS, parse_file_bytes


class FileParserTests(unittest.TestCase):
    def test_parses_docx_paragraphs_and_tables(self):
        from docx import Document

        doc = Document()
        doc.add_paragraph("实验目的：理解计算机组成原理中的数据通路。")
        table = doc.add_table(rows=2, cols=2)
        table.cell(0, 0).text = "模块"
        table.cell(0, 1).text = "功能"
        table.cell(1, 0).text = "ALU"
        table.cell(1, 1).text = "算术逻辑运算"
        buf = io.BytesIO()
        doc.save(buf)

        parsed = parse_file_bytes("实验报告模板——计算机组成原理.docx", buf.getvalue())
        self.assertEqual(parsed["category"], "word")
        self.assertEqual(parsed["extension"], "docx")
        self.assertIn("数据通路", parsed["extracted_text"])
        self.assertIn("ALU | 算术逻辑运算", parsed["extracted_text"])
        self.assertIsNone(parsed["image_data_url"])

    def test_parses_pptx_slides_and_notes(self):
        from pptx import Presentation

        prs = Presentation()
        slide = prs.slides.add_slide(prs.slide_layouts[1])
        slide.shapes.title.text = "软件需求工程"
        slide.placeholders[1].text = "数据流图包含加工、数据流与数据存储。"
        slide.notes_slide.notes_text_frame.text = "课堂重点提醒"
        buf = io.BytesIO()
        prs.save(buf)

        parsed = parse_file_bytes("chapter3.pptx", buf.getvalue())
        self.assertEqual(parsed["category"], "ppt")
        self.assertIn("[第 1 页幻灯片]", parsed["extracted_text"])
        self.assertIn("软件需求工程", parsed["extracted_text"])
        self.assertIn("[备注] 课堂重点提醒", parsed["extracted_text"])

    def test_parses_xlsx_and_csv(self):
        import openpyxl

        wb = openpyxl.Workbook()
        ws = wb.active
        ws.title = "Scores"
        ws.append(["学号", "成绩"])
        ws.append(["202601", 95])
        buf = io.BytesIO()
        wb.save(buf)

        parsed_xlsx = parse_file_bytes("scores.xlsx", buf.getvalue())
        self.assertEqual(parsed_xlsx["category"], "excel")
        self.assertIn("[工作表: Scores]", parsed_xlsx["extracted_text"])
        self.assertIn("202601 | 95", parsed_xlsx["extracted_text"])

        csv_bytes = "名称,状态\n模块A,完成\n".encode("utf-8-sig")
        parsed_csv = parse_file_bytes("tasks.csv", csv_bytes)
        self.assertEqual(parsed_csv["category"], "excel")
        self.assertIn("模块A | 完成", parsed_csv["extracted_text"])

    def test_parses_native_pdf_text(self):
        import pymupdf

        doc = pymupdf.open()
        page = doc.new_page()
        page.insert_text((72, 72), "Software Engineering Black-box Testing Specification Guide")
        pdf_bytes = doc.tobytes()
        doc.close()

        parsed = parse_file_bytes("spec.pdf", pdf_bytes)
        self.assertEqual(parsed["category"], "pdf")
        self.assertIn("Black-box Testing", parsed["extracted_text"])

    def test_fastapi_upload_endpoint_returns_camel_case_json(self):
        import asyncio
        from starlette.datastructures import UploadFile
        from app import parse_uploaded_files

        upload = UploadFile(file=io.BytesIO("项目说明\n支持上传".encode("utf-8")), filename="readme.md")
        response = asyncio.run(parse_uploaded_files(files=[upload]))
        dumped = response.dict(by_alias=True)
        self.assertEqual(len(dumped["files"]), 1)
        item = dumped["files"][0]
        self.assertEqual(item["name"], "readme.md")
        self.assertEqual(item["category"], "text")
        self.assertIn("支持上传", item["extractedText"])
        self.assertIn("summaryHint", item)

    def test_parses_image_into_data_url_and_ocr(self):
        img = Image.new("RGB", (480, 140), (255, 255, 255))
        draw = ImageDraw.Draw(img)
        draw.text((24, 52), "SOFTWARE QA 2026", fill=(10, 10, 10))
        buf = io.BytesIO()
        img.save(buf, format="PNG")

        parsed = parse_file_bytes("diagram.png", buf.getvalue(), "image/png")
        self.assertEqual(parsed["category"], "image")
        self.assertTrue(parsed["image_data_url"].startswith("data:image/"))
        self.assertEqual(parsed["mime_type"], "image/png")

    def test_rejects_legacy_binary_formats_and_oversized_text_truncates(self):
        with self.assertRaisesRegex(ValueError, ".docx"):
            parse_file_bytes("legacy.doc", b"dummy")
        with self.assertRaisesRegex(ValueError, "不支持"):
            parse_file_bytes("archive.zip", b"dummy")

        long_text = ("测试文本行\n" * 4000).encode("utf-8")
        parsed = parse_file_bytes("notes.md", long_text)
        self.assertEqual(parsed["category"], "text")
        self.assertTrue(parsed["truncated"])
        self.assertLessEqual(len(parsed["extracted_text"]), MAX_EXTRACTED_CHARS + 40)

    def test_rejects_xlsm_svg_spoofed_magic_zip_bomb_and_oversized_streaming_upload(self):
        import asyncio
        import zipfile
        from fastapi import HTTPException
        from starlette.datastructures import UploadFile
        from app import parse_uploaded_files
        from file_parser import MAX_FILE_BYTES

        with self.assertRaisesRegex(ValueError, "不支持"):
            parse_file_bytes("macro.xlsm", b"PK\x03\x04dummy")

        with self.assertRaisesRegex(ValueError, "不支持"):
            parse_file_bytes("vector.svg", b"<svg xmlns='http://www.w3.org/2000/svg'/>", "image/svg+xml")

        with self.assertRaisesRegex(ValueError, "魔数校验失败"):
            parse_file_bytes("fake.png", b"<svg>not png</svg>", "image/png")

        with self.assertRaisesRegex(ValueError, "PDF"):
            parse_file_bytes("fake.pdf", b"NOT_A_PDF", "application/pdf")

        # Zip Bomb: 超过 MAX_ZIP_ENTRIES=500 条目应被拒绝
        bomb_buf = io.BytesIO()
        with zipfile.ZipFile(bomb_buf, "w") as zf:
            for i in range(505):
                zf.writestr(f"entry_{i}.xml", "a")
        with self.assertRaisesRegex(ValueError, "过多压缩条目"):
            parse_file_bytes("bomb.docx", bomb_buf.getvalue())

        # 文件名路径穿越与控制字符清洗，且忽略客户端伪造 content_type
        sanitized = parse_file_bytes("../../etc/evil\r\nname.txt", b"hello world", "text/html")
        self.assertEqual(sanitized["name"], "evil name.txt")
        self.assertEqual(sanitized["mime_type"], "text/plain")

        # 流式读取超过 15 MB 提前阻断为 400
        oversized = UploadFile(file=io.BytesIO(b"A" * (MAX_FILE_BYTES + 1024)), filename="huge.txt")
        with self.assertRaises(HTTPException) as ctx:
            asyncio.run(parse_uploaded_files(files=[oversized]))
        self.assertEqual(ctx.exception.status_code, 400)


if __name__ == "__main__":
    unittest.main()
