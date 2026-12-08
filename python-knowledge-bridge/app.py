from __future__ import annotations

import asyncio
import logging
from typing import List

from fastapi import FastAPI, File, HTTPException, UploadFile
from fastapi.responses import Response

from config import Settings
from file_parser import MAX_FILES_PER_REQUEST, MAX_FILE_BYTES, parse_file_bytes
from models import ParseFilesResponse, RetrieveRequest, RetrieveResponse, TtsSynthesizeRequest
from service import KnowledgeService
from tts_service import synthesize_speech, warmup_voice_clone


settings = Settings.from_env()
logger = logging.getLogger("uvicorn.error")
knowledge_service = KnowledgeService(settings)
app = FastAPI(title="Software Learning Knowledge & TTS Bridge", version="0.2.0")


@app.get("/health")
def health() -> dict:
    return {
        "status": "UP",
        "project_root": str(settings.project_root),
        "scoring_model_path": str(settings.scoring_model_path),
        "nebula": f"{settings.nebula_host}:{settings.nebula_port}",
    }


@app.post("/api/knowledge/retrieve", response_model=RetrieveResponse)
def retrieve(request: RetrieveRequest) -> RetrieveResponse:
    try:
        return knowledge_service.retrieve(request)
    except Exception as exc:
        logger.exception("知识图谱检索失败: %s", exc)
        raise HTTPException(status_code=503, detail=f"知识检索服务不可用: {exc}") from exc


@app.post("/api/tts/synthesize")
async def synthesize_tts(request: TtsSynthesizeRequest) -> Response:
    try:
        audio_bytes, voice_used = await synthesize_speech(
            text=request.text,
            voice=request.voice,
            rate=request.rate,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except asyncio.TimeoutError as exc:
        raise HTTPException(status_code=504, detail="语音合成超时") from exc
    except Exception as exc:
        raise HTTPException(status_code=503, detail=f"语音合成服务暂不可用: {exc}") from exc

    return Response(
        content=audio_bytes,
        media_type="audio/mpeg",
        headers={
            "Cache-Control": "no-store",
            "X-TTS-Voice": voice_used,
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
        raise HTTPException(status_code=500, detail=f"文件解析失败: {exc}") from exc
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