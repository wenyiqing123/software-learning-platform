from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
import contextvars
import hmac
import logging
import re
import uuid
from typing import List, Optional

from fastapi import Depends, FastAPI, File, HTTPException, Query, Request, UploadFile
from fastapi.responses import JSONResponse, Response

from config import Settings
from file_parser import MAX_FILES_PER_REQUEST, MAX_FILE_BYTES, parse_file_bytes, parse_pptx_slides
from models import (
    GraphSnapshotResponse,
    ParseFilesResponse,
    ParsePptxSlidesResponse,
    RetrieveRequest,
    RetrieveResponse,
    TriplesUpsertRequest,
    TriplesUpsertResponse,
    TtsSynthesizeRequest,
)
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


@asynccontextmanager
async def lifespan(app_instance: FastAPI):
    warmup_task = asyncio.create_task(asyncio.to_thread(warmup_voice_clone))
    app_instance.state.warmup_task = warmup_task
    try:
        yield
    finally:
        if not warmup_task.done():
            warmup_task.cancel()
            try:
                await warmup_task
            except asyncio.CancelledError:
                pass
            except Exception as exc:
                logger.warning("[traceId=-] 语音预热任务退出异常: %s", exc)
        knowledge_service.close()


app = FastAPI(title="Software Learning Knowledge & TTS Bridge", version="0.2.0", lifespan=lifespan)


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


def _require_internal_token(request: Request) -> None:
    configured = (getattr(settings, "internal_token", "") or "").strip()
    if not configured:
        logger.warning("[traceId=%s] 拒绝访问内部接口：未配置 PYTHON_BRIDGE_INTERNAL_TOKEN", REQUEST_ID_CTX.get())
        raise HTTPException(status_code=403, detail="内部服务鉴权令牌未配置，已拒绝访问")
    supplied = (request.headers.get("X-Internal-Token") or "").strip()
    if not supplied:
        raise HTTPException(status_code=401, detail="缺少内部服务认证令牌 X-Internal-Token")
    if not hmac.compare_digest(configured, supplied):
        logger.warning("[traceId=%s] 拒绝访问内部接口：X-Internal-Token 校验失败", REQUEST_ID_CTX.get())
        raise HTTPException(status_code=403, detail="内部服务认证令牌无效")


@app.get("/health")
def health() -> dict:
    return {
        "status": "UP",
        "nebulaConfigured": bool(settings.nebula_host and settings.nebula_port),
        "scoringModelConfigured": bool(settings.scoring_model_path),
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
            raw_buf = bytearray()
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
                raw_buf.extend(chunk)
            raw = bytes(raw_buf)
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


@app.post(
    "/internal/files/parse-pptx-slides",
    response_model=ParsePptxSlidesResponse,
    dependencies=[Depends(_require_internal_token)],
)
async def parse_pptx_slides_internal(file: UploadFile = File(...)) -> ParsePptxSlidesResponse:
    chunk_size = 64 * 1024
    raw_buf = bytearray()
    file_bytes = 0
    try:
        while True:
            chunk = await file.read(chunk_size)
            if not chunk:
                break
            file_bytes += len(chunk)
            if file_bytes > MAX_FILE_BYTES:
                raise ValueError(f"文件 {file.filename or '未命名课件'} 超过 15 MB 大小限制")
            raw_buf.extend(chunk)
        raw = bytes(raw_buf)
        parsed = await asyncio.to_thread(
            parse_pptx_slides,
            file.filename or "未命名课件.pptx",
            raw,
        )
        return ParsePptxSlidesResponse(**parsed)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except Exception as exc:
        logger.exception("[traceId=%s] PPTX 逐页结构化解析失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=500, detail="PPTX 逐页解析失败") from exc
    finally:
        await file.close()


@app.post(
    "/internal/knowledge/triples/upsert",
    response_model=TriplesUpsertResponse,
    dependencies=[Depends(_require_internal_token)],
)
def upsert_knowledge_triples_internal(request: TriplesUpsertRequest) -> TriplesUpsertResponse:
    try:
        return knowledge_service.upsert_triples(request)
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except Exception as exc:
        logger.exception("[traceId=%s] 知识图谱受控写入失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=503, detail="知识图谱写入服务暂不可用") from exc


@app.get(
    "/internal/knowledge/graph-snapshot",
    response_model=GraphSnapshotResponse,
    dependencies=[Depends(_require_internal_token)],
)
def get_knowledge_graph_snapshot_internal(
    space_id: int = Query(default=3, alias="spaceId", ge=1),
) -> GraphSnapshotResponse:
    try:
        return knowledge_service.get_graph_snapshot(space_id=space_id)
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except Exception as exc:
        logger.exception("[traceId=%s] 读取知识图谱拓扑快照失败", REQUEST_ID_CTX.get(), exc_info=exc)
        raise HTTPException(status_code=503, detail="知识图谱快照服务暂不可用") from exc


if __name__ == "__main__":
    import uvicorn

    uvicorn.run("app:app", host=settings.host, port=settings.port, reload=False)
