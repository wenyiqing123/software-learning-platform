from __future__ import annotations

import json
import os
import subprocess
import threading
from pathlib import Path
from typing import Dict, Optional, Tuple

import numpy as np
import torch

from .models import SynthesizerTrn

DEFAULT_ASSETS_DIR = Path(__file__).resolve().parent.parent / "assets" / "voice_clone"
FFMPEG_TIMEOUT_SECONDS = float(os.getenv("TTS_FFMPEG_TIMEOUT_SECONDS", "15"))


def _run_ffmpeg(cmd: list[str], input_bytes: bytes, empty_message: str) -> bytes:
    """带子进程超时保护地执行 ffmpeg 管道转换。"""
    try:
        proc = subprocess.run(
            cmd,
            input=input_bytes,
            capture_output=True,
            check=True,
            timeout=FFMPEG_TIMEOUT_SECONDS,
        )
    except subprocess.TimeoutExpired as exc:
        raise TimeoutError("ffmpeg 音频处理超时") from exc
    if not proc.stdout:
        raise RuntimeError(empty_message)
    return proc.stdout


def decode_audio_to_float32(data: bytes, sample_rate: int = 22050) -> np.ndarray:
    """使用 ffmpeg 将任意输入音频字节解码为单声道 float32 PCM 数组。"""
    stdout = _run_ffmpeg(
        [
            "ffmpeg",
            "-v",
            "error",
            "-i",
            "pipe:0",
            "-ac",
            "1",
            "-ar",
            str(sample_rate),
            "-f",
            "f32le",
            "pipe:1",
        ],
        data,
        "音频解码结果为空",
    )
    return np.frombuffer(stdout, dtype=np.float32).copy()


def _trim_edge_silence(audio: np.ndarray, sample_rate: int) -> np.ndarray:
    """裁剪句首与句尾冗余静音，保留 25ms/45ms 柔和过渡以减少音文起止漂移与句间停顿。"""
    arr = np.asarray(audio, dtype=np.float32).reshape(-1)
    if arr.size == 0 or sample_rate <= 0:
        return arr

    peak = float(np.max(np.abs(arr)))
    if peak <= 1e-4:
        return arr

    hop = max(1, int(sample_rate * 0.01))
    thresh = max(peak * 0.025, 0.008)
    n_frames = arr.size // hop
    if n_frames < 4:
        return arr

    frame_peaks = np.max(np.abs(arr[: n_frames * hop].reshape(n_frames, hop)), axis=1)
    active = np.flatnonzero(frame_peaks >= thresh)
    if active.size == 0:
        return arr

    lead_pad = int(sample_rate * 0.025)
    tail_pad = int(sample_rate * 0.045)
    start = max(0, int(active[0]) * hop - lead_pad)
    end = min(arr.size, int(active[-1] + 1) * hop + tail_pad)
    if end - start < max(hop * 2, int(sample_rate * 0.08)):
        return arr

    trimmed = arr[start:end].copy()
    fade_in = min(int(sample_rate * 0.01), trimmed.size // 4)
    fade_out = min(int(sample_rate * 0.015), trimmed.size // 4)
    if fade_in > 1:
        trimmed[:fade_in] *= np.linspace(0.0, 1.0, fade_in, dtype=np.float32)
    if fade_out > 1:
        trimmed[-fade_out:] *= np.linspace(1.0, 0.0, fade_out, dtype=np.float32)
    return trimmed


def encode_float32_to_mp3(audio: np.ndarray, sample_rate: int = 22050, bitrate: str = "192k") -> bytes:
    """将 float32 单声道音频裁剪首尾静音并编码为 MP3 字节流，并做防削波电平保护。"""
    arr = _trim_edge_silence(audio, sample_rate=sample_rate)
    if arr.size == 0:
        raise RuntimeError("待编码音频为空")

    peak = float(np.max(np.abs(arr)))
    if peak > 0.88:
        arr = arr * (0.88 / peak)
    elif 1e-5 < peak < 0.35:
        arr = arr * min(3.5, 0.72 / peak)
    arr = np.clip(arr, -1.0, 1.0).astype(np.float32, copy=False)

    return _run_ffmpeg(
        [
            "ffmpeg",
            "-v",
            "error",
            "-f",
            "f32le",
            "-ar",
            str(sample_rate),
            "-ac",
            "1",
            "-i",
            "pipe:0",
            "-codec:a",
            "libmp3lame",
            "-b:a",
            bitrate,
            "-f",
            "mp3",
            "pipe:1",
        ],
        arr.tobytes(),
        "MP3 编码结果为空",
    )


def spectrogram_torch(
    y: torch.Tensor,
    n_fft: int,
    hop_size: int,
    win_size: int,
    window_cache: Dict[Tuple[str, int], torch.Tensor],
    cache_lock: threading.Lock,
) -> torch.Tensor:
    """PyTorch 2.x 兼容的线性幅度谱计算（对齐 OpenVoice V2 预处理参数）。"""
    key = (f"{y.dtype}_{y.device}", win_size)
    with cache_lock:
        win = window_cache.get(key)
        if win is None:
            win = torch.hann_window(win_size).to(dtype=y.dtype, device=y.device)
            window_cache[key] = win

    pad = int((n_fft - hop_size) / 2)
    y_padded = torch.nn.functional.pad(y.unsqueeze(1), (pad, pad), mode="reflect").squeeze(1)

    spec_complex = torch.stft(
        y_padded,
        n_fft,
        hop_length=hop_size,
        win_length=win_size,
        window=win,
        center=False,
        pad_mode="reflect",
        normalized=False,
        onesided=True,
        return_complex=True,
    )
    spec_real = torch.view_as_real(spec_complex)
    return torch.sqrt(spec_real.pow(2).sum(-1) + 1e-6)


class OpenVoiceToneConverter:
    """轻量纯 PyTorch OpenVoice V2 声纹转换器（线程安全单例）。"""

    def __init__(self, assets_dir: Optional[Path] = None) -> None:
        self.assets_dir = Path(assets_dir) if assets_dir else DEFAULT_ASSETS_DIR
        self._load_lock = threading.Lock()
        self._infer_lock = threading.Lock()
        self._window_lock = threading.Lock()
        self._window_cache: Dict[Tuple[str, int], torch.Tensor] = {}

        self._loaded = False
        self.device = torch.device("cpu")
        self.model: Optional[SynthesizerTrn] = None
        self.data_cfg: dict = {}
        self.source_se: Optional[torch.Tensor] = None
        self.target_se: Optional[torch.Tensor] = None
        self.profile: dict = {}

    @property
    def is_ready(self) -> bool:
        return (
            self._loaded
            and self.model is not None
            and self.source_se is not None
            and self.target_se is not None
        )

    def has_base_weights(self) -> bool:
        ckpt_dir = self.assets_dir / "openvoice_v2"
        return (ckpt_dir / "config.json").is_file() and (ckpt_dir / "checkpoint.pth").is_file()

    def has_full_profile(self) -> bool:
        return (
            self.has_base_weights()
            and (self.assets_dir / "source_se.pth").is_file()
            and (self.assets_dir / "target_se.pth").is_file()
            and (self.assets_dir / "profile.json").is_file()
        )

    def load_model(self, require_embeddings: bool = True) -> bool:
        with self._load_lock:
            if self._loaded and (not require_embeddings or self.is_ready):
                return True

            ckpt_dir = self.assets_dir / "openvoice_v2"
            cfg_path = ckpt_dir / "config.json"
            ckpt_path = ckpt_dir / "checkpoint.pth"
            if not cfg_path.is_file() or not ckpt_path.is_file():
                return False

            if self.model is None:
                cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
                self.data_cfg = cfg["data"]
                model = SynthesizerTrn(
                    0,
                    self.data_cfg["filter_length"] // 2 + 1,
                    n_speakers=self.data_cfg["n_speakers"],
                    **cfg["model"],
                ).to(self.device)
                model.eval()
                ckpt = torch.load(ckpt_path, map_location=self.device, weights_only=False)
                state_dict = ckpt["model"] if isinstance(ckpt, dict) and "model" in ckpt else ckpt
                model.load_state_dict(state_dict, strict=False)
                self.model = model

            profile_path = self.assets_dir / "profile.json"
            if profile_path.is_file():
                self.profile = json.loads(profile_path.read_text(encoding="utf-8"))

            src_path = self.assets_dir / "source_se.pth"
            tgt_path = self.assets_dir / "target_se.pth"
            if src_path.is_file() and tgt_path.is_file():
                self.source_se = torch.load(src_path, map_location=self.device, weights_only=False).to(self.device)
                self.target_se = torch.load(tgt_path, map_location=self.device, weights_only=False).to(self.device)
            elif require_embeddings:
                return False

            self._loaded = True
            return True

    def extract_se_from_audio(self, audio_f32: np.ndarray, chunk_seconds: float = 4.0) -> torch.Tensor:
        if not self.load_model(require_embeddings=False) or self.model is None:
            raise RuntimeError("OpenVoice V2 基础权重尚未就绪")

        sr = int(self.data_cfg.get("sampling_rate", 22050))
        chunk_len = max(sr * 2, int(sr * chunk_seconds))
        arr = np.asarray(audio_f32, dtype=np.float32).reshape(-1)
        segments = []
        if arr.size <= chunk_len * 1.25:
            segments.append(arr)
        else:
            for start in range(0, arr.size, chunk_len):
                seg = arr[start : start + chunk_len]
                if seg.size >= sr:
                    segments.append(seg)

        embeddings = []
        for seg in segments:
            y = torch.from_numpy(seg).unsqueeze(0).to(self.device)
            spec = spectrogram_torch(
                y,
                self.data_cfg["filter_length"],
                self.data_cfg["hop_length"],
                self.data_cfg["win_length"],
                self._window_cache,
                self._window_lock,
            )
            with torch.no_grad():
                g = self.model.ref_enc(spec.transpose(1, 2)).unsqueeze(-1)
                embeddings.append(g.detach().cpu())

        return torch.stack(embeddings, dim=0).mean(dim=0)

    def convert_float32(self, audio_f32: np.ndarray, tau: float = 0.35) -> np.ndarray:
        if not self.load_model(require_embeddings=True) or not self.is_ready:
            raise RuntimeError("声纹转换模型或参考向量未加载")

        assert self.model is not None
        assert self.source_se is not None
        assert self.target_se is not None

        arr = np.asarray(audio_f32, dtype=np.float32).reshape(-1)
        # 避免超短切片导致反射填充越界
        min_len = int(self.data_cfg.get("filter_length", 1024)) * 2
        if arr.size < min_len:
            arr = np.pad(arr, (0, min_len - arr.size))

        with self._infer_lock:
            with torch.no_grad():
                y = torch.from_numpy(arr).unsqueeze(0).to(self.device)
                spec = spectrogram_torch(
                    y,
                    self.data_cfg["filter_length"],
                    self.data_cfg["hop_length"],
                    self.data_cfg["win_length"],
                    self._window_cache,
                    self._window_lock,
                ).to(self.device)
                spec_lengths = torch.LongTensor([spec.size(-1)]).to(self.device)
                out = self.model.voice_conversion(
                    spec,
                    spec_lengths,
                    sid_src=self.source_se,
                    sid_tgt=self.target_se,
                    tau=tau,
                )[0][0, 0]
                return out.detach().cpu().float().numpy()

    def convert_mp3_bytes(self, src_mp3: bytes, tau: Optional[float] = None) -> bytes:
        sr = int(self.data_cfg.get("sampling_rate", 22050))
        audio_f32 = decode_audio_to_float32(src_mp3, sample_rate=sr)
        effective_tau = float(self.profile.get("tau", 0.35) if tau is None else tau)
        converted = self.convert_float32(audio_f32, tau=effective_tau)
        return encode_float32_to_mp3(converted, sample_rate=sr)


_CONVERTER_SINGLETON: Optional[OpenVoiceToneConverter] = None
_SINGLETON_LOCK = threading.Lock()


def get_tone_converter(assets_dir: Optional[Path] = None) -> OpenVoiceToneConverter:
    global _CONVERTER_SINGLETON
    env_dir = os.getenv("VOICE_CLONE_ASSETS_DIR")
    resolved_dir = Path(assets_dir) if assets_dir else (Path(env_dir) if env_dir else DEFAULT_ASSETS_DIR)
    with _SINGLETON_LOCK:
        if _CONVERTER_SINGLETON is None or _CONVERTER_SINGLETON.assets_dir != resolved_dir:
            _CONVERTER_SINGLETON = OpenVoiceToneConverter(resolved_dir)
        return _CONVERTER_SINGLETON


def extract_speaker_embedding(audio_f32: np.ndarray, assets_dir: Optional[Path] = None) -> torch.Tensor:
    return get_tone_converter(assets_dir).extract_se_from_audio(audio_f32)
