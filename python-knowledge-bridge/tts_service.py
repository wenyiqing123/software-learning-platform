from __future__ import annotations

import asyncio
from collections import OrderedDict
import json
import logging
import math
import os
import time
from typing import Dict, Optional, Tuple, Union
from weakref import WeakKeyDictionary

import edge_tts

from openvoice_lite.converter import get_tone_converter

logger = logging.getLogger(__name__)

CUSTOM_CLONE_VOICE_ID = "custom-audio-clone"
DEFAULT_TTS_VOICE = CUSTOM_CLONE_VOICE_ID
MAX_TTS_TEXT_LENGTH = 500
TTS_TIMEOUT_SECONDS = float(os.getenv("TTS_TIMEOUT_SECONDS", "20"))
TTS_EDGE_STAGE_CAP_SECONDS = 10.0
TTS_CACHE_MAX_ITEMS = 96

# 仅允许使用用户提供的专属克隆音色，彻底禁用其他音色
ALLOWED_TTS_VOICES = {
    CUSTOM_CLONE_VOICE_ID,
}

_TTS_CACHE: "OrderedDict[Tuple[str, str, str], Tuple[bytes, bool]]" = OrderedDict()
_LOOP_SEMAPHORES: "WeakKeyDictionary[asyncio.AbstractEventLoop, asyncio.Semaphore]" = WeakKeyDictionary()
_LOOP_INFLIGHT: "WeakKeyDictionary[asyncio.AbstractEventLoop, Dict[Tuple[str, str, str], asyncio.Task[Tuple[bytes, str, bool]]]]" = WeakKeyDictionary()


def clear_tts_cache() -> None:
    """清空内存 TTS 音频缓存。"""
    _TTS_CACHE.clear()


def _get_convert_semaphore() -> asyncio.Semaphore:
    loop = asyncio.get_running_loop()
    sem = _LOOP_SEMAPHORES.get(loop)
    if sem is None:
        sem = asyncio.Semaphore(1)
        _LOOP_SEMAPHORES[loop] = sem
    return sem


def _get_inflight_map() -> Dict[Tuple[str, str, str], "asyncio.Task[Tuple[bytes, str, bool]]"]:
    loop = asyncio.get_running_loop()
    inflight = _LOOP_INFLIGHT.get(loop)
    if inflight is None:
        inflight = {}
        _LOOP_INFLIGHT[loop] = inflight
    return inflight


def resolve_voice(voice: Optional[str]) -> str:
    candidate = (voice or "").strip() or CUSTOM_CLONE_VOICE_ID
    if candidate not in ALLOWED_TTS_VOICES:
        raise ValueError("仅支持专属克隆音色")
    return CUSTOM_CLONE_VOICE_ID


def normalize_rate(rate: Union[str, float, int, None]) -> str:
    if rate is None:
        return "+0%"
    if isinstance(rate, bool):
        raise ValueError("语速参数格式无效")

    if isinstance(rate, (int, float)):
        if not math.isfinite(float(rate)):
            raise ValueError("语速参数格式无效")
        clamped = min(1.5, max(0.7, float(rate)))
        pct = int(round((clamped - 1.0) * 100))
        return f"{pct:+d}%"

    if isinstance(rate, str):
        raw = rate.strip()
        if not raw:
            return "+0%"
        if raw.endswith("%"):
            num_part = raw[:-1].strip()
            try:
                pct_val = float(num_part)
            except ValueError as exc:
                raise ValueError("语速百分比格式无效") from exc
            if not math.isfinite(pct_val):
                raise ValueError("语速百分比格式无效")
            pct = int(round(min(50.0, max(-30.0, pct_val))))
            return f"{pct:+d}%"
        try:
            multiplier = float(raw)
        except ValueError as exc:
            raise ValueError("语速参数格式无效") from exc
        if not math.isfinite(multiplier):
            raise ValueError("语速参数格式无效")
        clamped = min(1.5, max(0.7, multiplier))
        pct = int(round((clamped - 1.0) * 100))
        return f"{pct:+d}%"

    raise ValueError("语速参数格式无效")


def _load_clone_profile() -> Tuple[str, str, Optional[float]]:
    base_voice = "zh-CN-XiaoyiNeural"
    base_pitch = "+0Hz"
    tau: Optional[float] = None
    try:
        converter = get_tone_converter()
        profile_path = converter.assets_dir / "profile.json"
        if profile_path.is_file():
            cfg = json.loads(profile_path.read_text(encoding="utf-8"))
            base_voice = str(cfg.get("baseVoice") or base_voice).strip() or base_voice
            base_pitch = str(cfg.get("basePitch") or base_pitch).strip() or base_pitch
            if cfg.get("tau") is not None:
                tau = float(cfg["tau"])
    except Exception as exc:
        logger.warning("读取声纹配置失败，将使用默认底模配置: %s", exc)
    return base_voice, base_pitch, tau


def warmup_voice_clone() -> bool:
    """在服务启动阶段后台预热 OpenVoice V2 权重、声纹向量与 PyTorch CPU 推理算子。"""
    try:
        converter = get_tone_converter()
        if not converter.has_full_profile():
            logger.info("未检测到完整声纹资产，将跳过 OpenVoice V2 预热")
            return False
        ready = converter.load_model(require_embeddings=True)
        if ready:
            import numpy as np

            sample_rate = int(converter.data_cfg.get("sampling_rate", 22050))
            warm_len = max(2048, int(sample_rate * 0.3))
            converter.convert_float32(np.zeros(warm_len, dtype=np.float32), tau=0.32)
        logger.info("OpenVoice V2 声纹克隆引擎及算子预热完成 (ready=%s)", ready)
        return ready
    except Exception as exc:
        logger.warning("OpenVoice V2 预热失败，将保持底模语音兜底: %s", exc)
        return False


async def _collect_tts_audio_once(text: str, voice: str, rate: str, pitch: str = "+0Hz") -> bytes:
    if pitch and pitch != "+0Hz":
        communicate = edge_tts.Communicate(text, voice, rate=rate, pitch=pitch)
    else:
        communicate = edge_tts.Communicate(text, voice, rate=rate)
    chunks = bytearray()
    async for chunk in communicate.stream():
        if chunk.get("type") == "audio":
            data = chunk.get("data")
            if data:
                chunks.extend(data)
    return bytes(chunks)


async def _collect_tts_audio(text: str, voice: str, rate: str, timeout: float, pitch: str = "+0Hz") -> bytes:
    deadline = time.monotonic() + max(0.001, float(timeout))
    last_exc: Optional[Exception] = None
    for attempt in range(2):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise asyncio.TimeoutError("底模语音合成超时")
        try:
            audio = await asyncio.wait_for(
                _collect_tts_audio_once(text, voice, rate, pitch=pitch),
                timeout=remaining,
            )
            if audio:
                return audio
            last_exc = RuntimeError("语音合成未返回音频数据")
        except asyncio.TimeoutError:
            raise
        except Exception as exc:
            last_exc = exc
            if attempt == 0:
                sleep_for = min(0.08, max(0.0, deadline - time.monotonic()))
                if sleep_for > 0:
                    await asyncio.sleep(sleep_for)
    if last_exc is not None:
        raise last_exc
    return b""


async def _synthesize_uncached(
    cleaned: str,
    resolved_rate: str,
    effective_timeout: float,
) -> Tuple[bytes, str, bool]:
    total_budget = max(0.001, float(effective_timeout))
    deadline = time.monotonic() + total_budget
    base_voice, base_pitch, profile_tau = _load_clone_profile()
    edge_budget = min(TTS_EDGE_STAGE_CAP_SECONDS, total_budget)
    raw_audio = await _collect_tts_audio(
        cleaned,
        base_voice,
        resolved_rate,
        timeout=edge_budget,
        pitch=base_pitch,
    )
    if not raw_audio:
        raise RuntimeError("语音合成未返回音频数据")

    converter = get_tone_converter()
    if not converter.has_full_profile():
        logger.warning("未检测到完整声纹资产，仅返回底模音频")
        return raw_audio, CUSTOM_CLONE_VOICE_ID, True

    sem = _get_convert_semaphore()
    remaining_for_sem = deadline - time.monotonic()
    if remaining_for_sem <= 0:
        raise asyncio.TimeoutError("TTS 合成超过总时间预算")
    await asyncio.wait_for(sem.acquire(), timeout=remaining_for_sem)
    try:
        remaining_for_convert = deadline - time.monotonic()
        if remaining_for_convert <= 0:
            raise asyncio.TimeoutError("TTS 合成超过总时间预算")
        converted = await asyncio.wait_for(
            asyncio.to_thread(converter.convert_mp3_bytes, raw_audio, profile_tau),
            timeout=remaining_for_convert,
        )
    finally:
        sem.release()
    if not converted:
        raise RuntimeError("声纹转换输出为空")
    return converted, CUSTOM_CLONE_VOICE_ID, False


async def synthesize_speech_with_meta(
    text: str,
    voice: Optional[str] = None,
    rate: Union[str, float, int, None] = None,
    timeout: Optional[float] = None,
) -> Tuple[bytes, str, bool]:
    cleaned = " ".join((text or "").split())
    if not cleaned:
        raise ValueError("合成文本不能为空")
    if len(cleaned) > MAX_TTS_TEXT_LENGTH:
        raise ValueError(f"合成文本长度不能超过 {MAX_TTS_TEXT_LENGTH} 字符")

    resolved_voice = resolve_voice(voice)
    resolved_rate = normalize_rate(rate)
    effective_timeout = TTS_TIMEOUT_SECONDS if timeout is None else timeout
    cache_key = (cleaned, resolved_rate, resolved_voice)

    cached = _TTS_CACHE.get(cache_key)
    if cached:
        _TTS_CACHE.move_to_end(cache_key)
        cached_audio, cached_degraded = cached
        return cached_audio, resolved_voice, cached_degraded

    inflight = _get_inflight_map()
    existing_task = inflight.get(cache_key)
    if existing_task is None:
        existing_task = asyncio.create_task(
            _synthesize_uncached(cleaned, resolved_rate, effective_timeout)
        )
        inflight[cache_key] = existing_task

    try:
        audio_bytes, voice_used, degraded = await asyncio.shield(existing_task)
    finally:
        if inflight.get(cache_key) is existing_task and existing_task.done():
            inflight.pop(cache_key, None)

    if audio_bytes:
        _TTS_CACHE[cache_key] = (audio_bytes, degraded)
        _TTS_CACHE.move_to_end(cache_key)
        while len(_TTS_CACHE) > TTS_CACHE_MAX_ITEMS:
            _TTS_CACHE.popitem(last=False)

    return audio_bytes, voice_used, degraded


async def synthesize_speech(
    text: str,
    voice: Optional[str] = None,
    rate: Union[str, float, int, None] = None,
    timeout: Optional[float] = None,
) -> Tuple[bytes, str]:
    audio_bytes, voice_used, _ = await synthesize_speech_with_meta(
        text=text,
        voice=voice,
        rate=rate,
        timeout=timeout,
    )
    return audio_bytes, voice_used
