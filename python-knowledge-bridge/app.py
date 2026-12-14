from __future__ import annotations

import asyncio
import contextvars
import logging
import re
import uuid
from typing import List, Optional

from fastapi import FastAPI, File, HTTPException, Request, UploadFile
from fastapi.responses import JSONResponse, Response

from config import Settings
from file_parser import MAX_FILES_PER_REQUEST, MAX_FILE_BYTES, parse_file_bytes
from models import ParseFilesResponse, RetrieveRequest, RetrieveResponse, TtsSynthesizeRequest
from service import KnowledgeService
from tts_service import synthesize_speech_with_meta, warmup_voice_clone

REQUEST_ID_CTX: contextvars.ContextVar[str] = contextvars.ContextVar("request_id", default="-")
_SAFE_REQUEST_ID_RE = re.compile(r"^[A-Za-z0-9._-]{1,64}$")


def _sanitize_request_id(raw: Optional[str]) -> str:
    candidate = (raw or "").strip()
    if candidate and _SAFE_REQUEST_ID_RE.fullmatch(candidate):
        return candidate
    return uuid.uuid4().hex


class _TraceIdLogFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        record.traceId = REQUEST_ID_CTX.get()
        return True


settings = Settings.from_env()
logger = logging.getLogger("uvicorn.error")
if not any(isinstance(flt, _TraceIdLogFilter) for flt in logger.filters):
    logger.addFilter(_TraceIdLogFilter())
knowledge_service = KnowledgeService(settings)
app = FastAPI(title="Software Learning Knowledge & TTS Bridge", version="0.2.0")


@app.middleware("http")
async def request_id_middleware(request: Request, call_next) -> Response:
    trace_id = _sanitize_request_id(request.headers.get("X-Request-Id"))
    token = REQUEST_ID_CTX.set(trace_id)
    request.state.trace_id = trace_id
    try:
        response = await call_next(request)
    except Exception as exc:
        logger.exception("[traceId=%s] 未捕获请求异常", trace_id, exc_info=exc)
        REQUEST_ID_CTX.reset(token)
        return JSONResponse(
            status_code=500,
            content={"detail": "服务内部错误，请稍后重试", "traceId": trace_id},
            headers={"X-Request-Id": trace_id},
        )
    finally:
        try:
            REQUEST_ID_CTX.reset(token)
        except ValueError:
            pass
    response.headers["X-Request-Id"] = trace_id
    return response


@app.get("/health")
def health() -> dict:
    return {
        "status": "UP",
        "project_root": str(settings.project_root),
        "scoring_model_path": str(settings.scoring_model_path),
        "nebula": f"{settings.nebula_host}:{settings.nebula_port}",
    }


@app.post("/api/knowledge/retrieve", response_model=RetrieveResponse, response_model_exclude_none=True)
def retrieve(request: RetrieveRequest) -> RetrieveResponse:
    try:
        return knowledge_service.retrieve(request)
    except Exception as exc:
        logger.exception("[traceId=%s] 知识图谱检索失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=503, detail="知识检索服务暂不可用") from exc


@app.post("/api/tts/synthesize")
async def synthesize_tts(request: TtsSynthesizeRequest) -> Response:
    try:
        audio_bytes, voice_used, degraded = await synthesize_speech_with_meta(
            text=request.text,
            voice=request.voice,
            rate=request.rate,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except (asyncio.TimeoutError, TimeoutError) as exc:
        logger.warning("[traceId=%s] 语音合成超时", REQUEST_ID_CTX.get())
        raise HTTPException(status_code=504, detail="语音合成超时") from exc
    except Exception as exc:
        logger.exception("[traceId=%s] 语音合成失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=503, detail="语音合成服务暂不可用") from exc

    return Response(
        content=audio_bytes,
        media_type="audio/mpeg",
        headers={
            "Cache-Control": "no-store",
            "X-TTS-Voice": voice_used,
            "X-TTS-Degraded": "true" if degraded else "false",
        },
    )


@app.post("/api/files/parse", response_model=ParseFilesResponse)
async def parse_uploaded_files(files: List[UploadFile] = File(...)) -> ParseFilesResponse:
    if not files:
        raise HTTPException(status_code=400, detail="请至少选择一个文件")
    if len(files) > MAX_FILES_PER_REQUEST:
        raise HTTPException(status_code=400, detail=f"单次最多上传 {MAX_FILES_PER_REQUEST} 个文件")

    parsed_items = []
    chunk_size = 64 * 1024
    max_total_bytes = 30 * 1024 * 1024
    total_bytes = 0
    try:
        for upload in files:
            chunks: list[bytes] = []
            file_bytes = 0
            while True:
                chunk = await upload.read(chunk_size)
                if not chunk:
                    break
                file_bytes += len(chunk)
                if file_bytes > MAX_FILE_BYTES:
                    raise ValueError(f"文件 {upload.filename or '未命名文件'} 超过 15 MB 大小限制")
                total_bytes += len(chunk)
                if total_bytes > max_total_bytes:
                    raise ValueError("单次批量上传总大小超过 30 MB 限制")
                chunks.append(chunk)
            raw = b"".join(chunks)
            parsed = await asyncio.to_thread(
                parse_file_bytes,
                upload.filename or "未命名文件",
                raw,
                upload.content_type,
            )
            parsed_items.append(parsed)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except Exception as exc:
        logger.exception("[traceId=%s] 文件解析失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=500, detail="文件解析失败") from exc
    finally:
        for upload in files:
            await upload.close()

    return ParseFilesResponse(files=parsed_items)


@app.on_event("startup")
async def startup_warmup() -> None:
    asyncio.create_task(asyncio.to_thread(warmup_voice_clone))


@app.on_event("shutdown")
def shutdown() -> None:
    knowledge_service.close()


if __name__ == "__main__":
    import uvicorn

    uvicorn.run("app:app", host=settings.host, port=settings.port, reload=False)