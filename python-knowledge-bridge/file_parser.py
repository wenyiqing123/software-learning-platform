from __future__ import annotations

import base64
import csv
import io
import logging
import re
import threading
import uuid
import zipfile
from pathlib import Path
from typing import Any, Optional

from PIL import Image

LOG = logging.getLogger("file_parser")

MAX_FILES_PER_REQUEST = 5
MAX_FILE_BYTES = 15 * 1024 * 1024
MAX_EXTRACTED_CHARS = 12_000
MAX_PDF_PAGES = 40
MAX_PDF_OCR_PAGES = 12
MAX_PDF_OCR_EDGE_PX = 2048
MAX_PPT_SLIDES = 80
MAX_PPTX_SLIDES = 120
MAX_SLIDE_CHARS = 4000
MAX_SHEETS = 10
MAX_SHEET_ROWS = 200
MAX_IMAGE_EDGE_PX = 768
MAX_PNG_INLINE_BYTES = 450_000
MIN_PDF_NATIVE_TEXT_CHARS = 25
MAX_ZIP_ENTRIES = 500
MAX_ZIP_UNCOMPRESSED_BYTES = 60 * 1024 * 1024
MAX_ZIP_COMPRESSION_RATIO = 100
MAX_FILENAME_LEN = 120

Image.MAX_IMAGE_PIXELS = 25_000_000

LEGACY_BINARY_HINTS = {
    ".doc": "暂不支持旧版二进制 .doc 格式，请先另存为 .docx 或 PDF 后再上传",
    ".ppt": "暂不支持旧版二进制 .ppt 格式，请先另存为 .pptx 或导出 PDF 后再上传",
    ".xls": "暂不支持旧版二进制 .xls 格式，请先另存为 .xlsx 或 .csv 后再上传",
}

IMAGE_MIME_BY_EXT = {
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".webp": "image/webp",
    ".bmp": "image/bmp",
    ".gif": "image/gif",
}

SAFE_MIME_BY_EXT = {
    ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    ".xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    ".pdf": "application/pdf",
    ".csv": "text/csv",
    ".tsv": "text/tab-separated-values",
}

CODE_EXTENSIONS = {
    ".json", ".yaml", ".yml", ".xml", ".sql", ".java", ".py", ".ts", ".tsx",
    ".js", ".jsx", ".vue", ".html", ".css", ".c", ".cpp", ".h", ".sh", ".ps1",
}
TEXT_EXTENSIONS = {".txt", ".md", ".markdown", ".log"}

_OCR_LOCK = threading.Lock()
_OCR_ENGINE: Any = None


def _get_ocr_engine():
    global _OCR_ENGINE
    if _OCR_ENGINE is not None:
        return _OCR_ENGINE
    with _OCR_LOCK:
        if _OCR_ENGINE is None:
            from rapidocr_onnxruntime import RapidOCR

            _OCR_ENGINE = RapidOCR()
    return _OCR_ENGINE


def _ocr_rgb_image(rgb_image: Image.Image) -> str:
    try:
        import numpy as np

        engine = _get_ocr_engine()
        with _OCR_LOCK:
            result, _ = engine(np.asarray(rgb_image))
        if not result:
            return ""
        lines = [str(item[1]).strip() for item in result if len(item) >= 2 and str(item[1]).strip()]
        return "\n".join(lines)
    except Exception as exc:
        LOG.warning("OCR skipped after error (%s)", type(exc).__name__)
        return ""


def _detect_text_encoding(sample: bytes) -> str:
    for encoding in ("utf-8-sig", "utf-8", "gb18030", "latin-1"):
        try:
            sample.decode(encoding)
            return encoding
        except UnicodeDecodeError:
            continue
    return "utf-8"


def _decode_text_bytes(raw: bytes) -> str:
    for encoding in ("utf-8-sig", "utf-8", "gb18030", "latin-1"):
        try:
            return raw.decode(encoding)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", errors="replace")


def _clean_text(text: str) -> tuple[str, bool]:
    normalized = text.replace("\r\n", "\n").replace("\r", "\n")
    normalized = re.sub(r"\n{3,}", "\n\n", normalized).strip()
    if len(normalized) <= MAX_EXTRACTED_CHARS:
        return normalized, False
    truncated = normalized[:MAX_EXTRACTED_CHARS].rstrip() + "\n...[内容过长，已保留前 12000 字]"
    return truncated, True


def _format_table_rows(rows: list[list[str]]) -> list[str]:
    formatted: list[str] = []
    for row in rows:
        cells = [cell.replace("\n", " ").strip() for cell in row]
        if any(cells):
            formatted.append(" | ".join(cells))
    return formatted


def _validate_office_zip(raw: bytes, clean_name: str) -> None:
    if not raw.startswith(b"PK\x03\x04"):
        raise ValueError(f"文件 {clean_name} 不是有效的 Office OOXML 文档")
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as zf:
            infos = zf.infolist()
            if len(infos) > MAX_ZIP_ENTRIES:
                raise ValueError(f"文件 {clean_name} 包含过多压缩条目，已拒绝解析")
            total_uncompressed = 0
            for info in infos:
                if info.file_size < 0 or info.compress_size < 0:
                    raise ValueError(f"文件 {clean_name} 压缩头异常")
                if info.filename.lower().endswith("vbaproject.bin"):
                    raise ValueError(f"文件 {clean_name} 包含禁用宏脚本，已拒绝解析")
                total_uncompressed += info.file_size
                if total_uncompressed > MAX_ZIP_UNCOMPRESSED_BYTES:
                    raise ValueError(f"文件 {clean_name} 解压体积超出安全上限，已拒绝解析")
                if info.file_size > 1024 * 1024:
                    if info.compress_size == 0 or (info.file_size / info.compress_size) > MAX_ZIP_COMPRESSION_RATIO:
                        raise ValueError(f"文件 {clean_name} 压缩比异常，已拒绝解析")
    except zipfile.BadZipFile as exc:
        raise ValueError(f"文件 {clean_name} 不是有效的压缩包结构") from exc


def _validate_pdf_magic(raw: bytes, clean_name: str) -> None:
    if not raw.lstrip(b"\x00\t\r\n ").startswith(b"%PDF-"):
        raise ValueError(f"文件 {clean_name} 不是有效的 PDF 文件")


def _detect_image_mime(raw: bytes) -> Optional[str]:
    if raw.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if raw.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if raw.startswith((b"GIF87a", b"GIF89a")):
        return "image/gif"
    if len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return "image/webp"
    if raw.startswith(b"BM"):
        return "image/bmp"
    return None


def _parse_docx(raw: bytes) -> tuple[str, str]:
    from docx import Document

    document = Document(io.BytesIO(raw))
    blocks: list[str] = []
    for paragraph in document.paragraphs:
        text = paragraph.text.strip()
        if text:
            blocks.append(text)
    for index, table in enumerate(document.tables, start=1):
        rows = [[cell.text.strip() for cell in row.cells] for row in table.rows]
        lines = _format_table_rows(rows)
        if lines:
            blocks.append(f"[表格 {index}]\n" + "\n".join(lines))
    joined, _ = _clean_text("\n\n".join(blocks))
    return joined, f"Word 文档 · {len(joined)} 字"


def _parse_pdf(raw: bytes) -> tuple[str, str]:
    import pymupdf

    doc = pymupdf.open(stream=raw, filetype="pdf")
    total_pages = len(doc)
    page_limit = min(total_pages, MAX_PDF_PAGES)
    sections: list[str] = []
    ocr_pages_used = 0
    ocr_skipped = False

    try:
        for page_index in range(page_limit):
            page = doc[page_index]
            page_text = page.get_text("text").strip()
            if len(page_text) < MIN_PDF_NATIVE_TEXT_CHARS:
                if ocr_pages_used < MAX_PDF_OCR_PAGES:
                    rect = page.rect
                    longest_pt = max(float(rect.width), float(rect.height), 1.0)
                    zoom = min(150.0 / 72.0, MAX_PDF_OCR_EDGE_PX / longest_pt)
                    zoom = max(zoom, 0.2)
                    pix = page.get_pixmap(matrix=pymupdf.Matrix(zoom, zoom))
                    rgb = Image.frombytes("RGB", [pix.width, pix.height], pix.samples)
                    ocr_text = _ocr_rgb_image(rgb).strip()
                    ocr_pages_used += 1
                    if ocr_text:
                        page_text = f"{page_text}\n{ocr_text}".strip() if page_text else ocr_text
                else:
                    ocr_skipped = True
            if page_text:
                sections.append(f"[第 {page_index + 1} 页]\n{page_text}")
    finally:
        doc.close()

    if total_pages > page_limit:
        sections.append(f"...[PDF 共 {total_pages} 页，仅解析前 {page_limit} 页]")
    if ocr_skipped:
        sections.append(f"...[扫描页较多，仅对前 {MAX_PDF_OCR_PAGES} 页执行 OCR]")

    joined, _ = _clean_text("\n\n".join(sections))
    hint = f"PDF · {total_pages} 页" + (f"（含 {ocr_pages_used} 页 OCR）" if ocr_pages_used else "")
    return joined, hint


def _parse_pptx(raw: bytes) -> tuple[str, str]:
    from pptx import Presentation

    presentation = Presentation(io.BytesIO(raw))
    slides = list(presentation.slides)
    total_slides = len(slides)
    sections: list[str] = []

    for index, slide in enumerate(slides[:MAX_PPT_SLIDES], start=1):
        lines: list[str] = []
        for shape in slide.shapes:
            if shape.has_text_frame:
                for paragraph in shape.text_frame.paragraphs:
                    text = paragraph.text.strip()
                    if text:
                        lines.append(text)
            if shape.has_table:
                rows = [[cell.text.strip() for cell in row.cells] for row in shape.table.rows]
                lines.extend(_format_table_rows(rows))
        if slide.has_notes_slide and slide.notes_slide.notes_text_frame:
            notes = slide.notes_slide.notes_text_frame.text.strip()
            if notes:
                lines.append(f"[备注] {notes}")
        if lines:
            sections.append(f"[第 {index} 页幻灯片]\n" + "\n".join(lines))

    if total_slides > MAX_PPT_SLIDES:
        sections.append(f"...[PPT 共 {total_slides} 页，仅解析前 {MAX_PPT_SLIDES} 页]")
    joined, _ = _clean_text("\n\n".join(sections))
    return joined, f"PPT · {total_slides} 张幻灯片"


def parse_pptx_slides(
    filename: str,
    raw: bytes,
    max_slides: int = MAX_PPTX_SLIDES,
    max_slide_chars: int = MAX_SLIDE_CHARS,
) -> dict[str, Any]:
    """面向建课流水线的逐页 PPTX 结构化解析，保留标题、正文、表格与讲者备注及页码溯源。"""
    clean_name = _sanitize_filename(filename)
    ext = Path(clean_name).suffix.lower()
    if ext == ".ppt":
        raise ValueError(LEGACY_BINARY_HINTS[".ppt"])
    if ext != ".pptx":
        raise ValueError(f"仅支持上传 .pptx 课件，不支持 {ext or '未知'} 格式")
    if not raw:
        raise ValueError(f"文件 {clean_name} 内容为空")
    if len(raw) > MAX_FILE_BYTES:
        raise ValueError(f"文件 {clean_name} 超过 15 MB 大小限制")

    _validate_office_zip(raw, clean_name)
    with zipfile.ZipFile(io.BytesIO(raw)) as zf:
        names = {info.filename.lower() for info in zf.infolist()}
        if "ppt/presentation.xml" not in names:
            raise ValueError(f"文件 {clean_name} 缺少有效的 PPTX 演示文稿结构")
        slide_entries = [name for name in names if re.fullmatch(r"ppt/slides/slide\d+\.xml", name)]
        if len(slide_entries) > max(max_slides * 3, 360):
            raise ValueError(f"文件 {clean_name} 包含过多幻灯片条目，已拒绝解析")

    from pptx import Presentation

    try:
        presentation = Presentation(io.BytesIO(raw))
    except Exception as exc:
        raise ValueError(f"无法解析 PPTX 文件 {clean_name}: {exc}") from exc

    all_slides = list(presentation.slides)
    total_slides = len(all_slides)
    effective_limit = max(1, min(MAX_PPTX_SLIDES, max_slides))
    char_limit = max(200, min(MAX_SLIDE_CHARS, max_slide_chars))
    truncated = total_slides > effective_limit

    parsed_slides: list[dict[str, Any]] = []
    for slide_no, slide in enumerate(all_slides[:effective_limit], start=1):
        title_text = ""
        title_shape = getattr(slide.shapes, "title", None)
        if title_shape is not None and getattr(title_shape, "has_text_frame", False):
            title_text = re.sub(r"\s+", " ", title_shape.text_frame.text or "").strip()

        body_lines: list[str] = []
        for shape in slide.shapes:
            if title_shape is not None and shape == title_shape:
                continue
            if shape.has_text_frame:
                for paragraph in shape.text_frame.paragraphs:
                    text = paragraph.text.strip()
                    if text:
                        body_lines.append(text)
            if shape.has_table:
                rows = [[cell.text.strip() for cell in row.cells] for row in shape.table.rows]
                body_lines.extend(_format_table_rows(rows))

        notes_text = ""
        if slide.has_notes_slide and slide.notes_slide.notes_text_frame:
            notes_raw = slide.notes_slide.notes_text_frame.text or ""
            notes_text = re.sub(r"\n{3,}", "\n\n", notes_raw.replace("\r\n", "\n").replace("\r", "\n")).strip()

        body_text = re.sub(r"\n{3,}", "\n\n", "\n".join(body_lines)).strip()
        if not title_text and body_lines:
            first_line = body_lines[0].strip()
            if 1 <= len(first_line) <= 60:
                title_text = first_line

        if len(title_text) > 200:
            title_text = title_text[:200].rstrip()
        remaining = max(0, char_limit - len(title_text))
        if len(body_text) > remaining:
            body_text = body_text[:remaining].rstrip()
            notes_text = ""
        else:
            notes_budget = max(0, remaining - len(body_text))
            if len(notes_text) > notes_budget:
                notes_text = notes_text[:notes_budget].rstrip()

        char_count = len(title_text) + len(body_text) + len(notes_text)
        if char_count == 0:
            continue
        parsed_slides.append(
            {
                "slide_no": slide_no,
                "title": title_text,
                "body_text": body_text,
                "notes_text": notes_text,
                "char_count": char_count,
            }
        )

    if not parsed_slides:
        raise ValueError(f"未能从 {clean_name} 中提取到有效幻灯片文字内容")

    return {
        "filename": clean_name,
        "total_slides": total_slides,
        "parsed_slides": len(parsed_slides),
        "truncated": truncated,
        "slides": parsed_slides,
    }


def _parse_excel(raw: bytes, ext: str) -> tuple[str, str]:
    if ext in {".csv", ".tsv"}:
        delimiter = "\t" if ext == ".tsv" else ","
        encoding = _detect_text_encoding(raw[:65536])
        sliced: list[list[str]] = []
        has_more = False
        with io.TextIOWrapper(io.BytesIO(raw), encoding=encoding, errors="replace", newline="") as text_stream:
            reader = csv.reader(text_stream, delimiter=delimiter)
            for row in reader:
                if len(sliced) >= MAX_SHEET_ROWS:
                    has_more = True
                    break
                sliced.append(row)
        lines = _format_table_rows(sliced)
        if has_more:
            lines.append(f"...[超过 {MAX_SHEET_ROWS} 行，仅保留前 {MAX_SHEET_ROWS} 行]")
        joined, _ = _clean_text("\n".join(lines))
        row_label = f"{len(sliced)}+" if has_more else str(len(sliced))
        return joined, f"表格 · {row_label} 行"

    import openpyxl

    workbook = openpyxl.load_workbook(io.BytesIO(raw), read_only=True, data_only=True)
    sections: list[str] = []
    sheet_names = workbook.sheetnames
    try:
        for name in sheet_names[:MAX_SHEETS]:
            sheet = workbook[name]
            rows: list[list[str]] = []
            truncated_rows = False
            for idx, row in enumerate(sheet.iter_rows(values_only=True), start=1):
                if idx > MAX_SHEET_ROWS:
                    truncated_rows = True
                    break
                rows.append(["" if cell is None else str(cell) for cell in row])
            lines = _format_table_rows(rows)
            if truncated_rows:
                lines.append(f"...[仅保留前 {MAX_SHEET_ROWS} 行]")
            if lines:
                sections.append(f"[工作表: {name}]\n" + "\n".join(lines))
    finally:
        workbook.close()

    if len(sheet_names) > MAX_SHEETS:
        sections.append(f"...[共 {len(sheet_names)} 个工作表，仅解析前 {MAX_SHEETS} 个]")
    joined, _ = _clean_text("\n\n".join(sections))
    return joined, f"Excel · {len(sheet_names)} 个工作表"


def _encode_image_data_url(rgb_image: Image.Image) -> str:
    working = rgb_image.copy()
    if max(working.size) > MAX_IMAGE_EDGE_PX:
        working.thumbnail((MAX_IMAGE_EDGE_PX, MAX_IMAGE_EDGE_PX), Image.Resampling.LANCZOS)

    png_buf = io.BytesIO()
    working.save(png_buf, format="PNG", optimize=True)
    png_bytes = png_buf.getvalue()
    if len(png_bytes) <= MAX_PNG_INLINE_BYTES:
        return "data:image/png;base64," + base64.b64encode(png_bytes).decode("ascii")

    jpg_buf = io.BytesIO()
    working.save(jpg_buf, format="JPEG", quality=86, optimize=True)
    return "data:image/jpeg;base64," + base64.b64encode(jpg_buf.getvalue()).decode("ascii")


def _parse_image(raw: bytes) -> tuple[str, str, str, str]:
    detected_mime = _detect_image_mime(raw)
    if not detected_mime:
        raise ValueError("图片魔数校验失败或格式不受支持，仅允许 PNG/JPEG/WEBP/GIF/BMP")
    try:
        with Image.open(io.BytesIO(raw)) as opened:
            orig_w, orig_h = opened.size
            if orig_w * orig_h > (Image.MAX_IMAGE_PIXELS or 25_000_000):
                raise ValueError("图片像素尺寸超出安全上限")
            rgb = opened.convert("RGB")
            data_url = _encode_image_data_url(rgb)
            ocr_raw = _ocr_rgb_image(rgb)
    except Image.DecompressionBombError as exc:
        raise ValueError("图片尺寸过大或存在解压炸弹风险，已拒绝解析") from exc

    ocr_clean, _ = _clean_text(ocr_raw)
    hint = f"图片 {orig_w}×{orig_h}" + (f" · 识别 {len(ocr_clean)} 字" if ocr_clean else " · 图像语义解析")
    return ocr_clean, hint, data_url, detected_mime


def _resolve_category(ext: str) -> str:
    if ext == ".docx":
        return "word"
    if ext == ".pdf":
        return "pdf"
    if ext == ".pptx":
        return "ppt"
    if ext in {".xlsx", ".csv", ".tsv"}:
        return "excel"
    if ext in IMAGE_MIME_BY_EXT:
        return "image"
    if ext in CODE_EXTENSIONS:
        return "code"
    if ext in TEXT_EXTENSIONS:
        return "text"
    return "unsupported"


def _sanitize_filename(filename: str) -> str:
    raw_name = (filename or "未命名文件").replace("\\", "/").split("/")[-1]
    stripped = "".join(" " if (ord(ch) < 32 or ord(ch) == 127) else ch for ch in raw_name)
    cleaned = re.sub(r"\s+", " ", stripped).strip().lstrip(".")
    if not cleaned:
        return "未命名文件"
    if len(cleaned) > MAX_FILENAME_LEN:
        suffix = Path(cleaned).suffix[:16]
        stem_budget = max(1, MAX_FILENAME_LEN - len(suffix))
        cleaned = cleaned[:stem_budget].rstrip() + suffix
    return cleaned or "未命名文件"


def parse_file_bytes(filename: str, raw: bytes, content_type: Optional[str] = None) -> dict[str, Any]:
    del content_type  # 不采信客户端声明的 Content-Type，统一以服务端扩展名与魔数检测为准
    clean_name = _sanitize_filename(filename)
    ext = Path(clean_name).suffix.lower()

    if not raw:
        raise ValueError(f"文件 {clean_name} 内容为空")
    if len(raw) > MAX_FILE_BYTES:
        raise ValueError(f"文件 {clean_name} 超过 15 MB 大小限制")
    if ext in LEGACY_BINARY_HINTS:
        raise ValueError(LEGACY_BINARY_HINTS[ext])

    category = _resolve_category(ext)
    if category == "unsupported":
        raise ValueError(f"暂不支持 {ext or '未知'} 格式文件，请上传 Word(.docx)、PDF、PPT(.pptx)、Excel/CSV、文本/代码或图片")

    image_data_url: Optional[str] = None
    mime_type = SAFE_MIME_BY_EXT.get(ext, "text/plain" if category in {"text", "code"} else "application/octet-stream")
    try:
        if category == "word":
            _validate_office_zip(raw, clean_name)
            text, hint = _parse_docx(raw)
        elif category == "pdf":
            _validate_pdf_magic(raw, clean_name)
            text, hint = _parse_pdf(raw)
        elif category == "ppt":
            _validate_office_zip(raw, clean_name)
            text, hint = _parse_pptx(raw)
        elif category == "excel":
            if ext == ".xlsx":
                _validate_office_zip(raw, clean_name)
            text, hint = _parse_excel(raw, ext)
        elif category == "image":
            text, hint, image_data_url, mime_type = _parse_image(raw)
        else:
            decoded = _decode_text_bytes(raw)
            text, _ = _clean_text(decoded)
            hint = f"{'代码' if category == 'code' else '文本'} · {len(text)} 字"
    except ValueError:
        raise
    except Exception as exc:
        raise ValueError(f"无法解析文件 {clean_name}: {exc}") from exc

    if category != "image" and not text.strip():
        raise ValueError(f"未能从 {clean_name} 中提取到有效文字内容")

    truncated = "...[内容过长，已保留前 12000 字]" in text
    return {
        "id": uuid.uuid4().hex[:12],
        "name": clean_name,
        "extension": ext.lstrip("."),
        "category": category,
        "mime_type": mime_type,
        "size_bytes": len(raw),
        "char_count": len(text),
        "truncated": truncated,
        "summary_hint": hint,
        "extracted_text": text,
        "image_data_url": image_data_url,
    }
