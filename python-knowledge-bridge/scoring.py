from __future__ import annotations

from collections import OrderedDict
import threading
from typing import List, Optional, Sequence, Tuple

import torch

from config import Settings


class SemanticScorer:
    def __init__(self, settings: Settings):
        self.settings = settings
        self._model = None
        self._util = None
        self._model_lock = threading.Lock()
        self._cache_lock = threading.RLock()
        self._max_cache_entries = max(0, int(getattr(settings, "scoring_cache_size", 2048)))
        self._triple_emb_cache: "OrderedDict[Tuple[int, str], torch.Tensor]" = OrderedDict()

    def _ensure_model(self):
        if self._model is not None:
            return
        with self._model_lock:
            if self._model is not None:
                return
            from sentence_transformers import SentenceTransformer, util

            model_path = str(self.settings.scoring_model_path)
            if self.settings.scoring_device == "auto":
                loaded_model = SentenceTransformer(model_path)
            else:
                loaded_model = SentenceTransformer(model_path, device=self.settings.scoring_device)
            self._util = util
            self._model = loaded_model

    @staticmethod
    def _normalize_1d(vec: torch.Tensor) -> torch.Tensor:
        cpu_vec = vec.detach().to(device="cpu", dtype=torch.float32)
        norm = torch.linalg.vector_norm(cpu_vec)
        if float(norm.item()) > 1e-12:
            cpu_vec = cpu_vec / norm
        return cpu_vec

    def invalidate_space(self, space_id: Optional[int] = None) -> None:
        with self._cache_lock:
            if space_id is None:
                self._triple_emb_cache.clear()
                return
            target = int(space_id)
            keys_to_drop = [key for key in self._triple_emb_cache.keys() if key[0] == target]
            for key in keys_to_drop:
                self._triple_emb_cache.pop(key, None)

    def score(self, question: str, triples: Sequence[Sequence[str]], space_id: int = 0) -> List[float]:
        if not triples:
            return []

        self._ensure_model()
        triple_texts = [" ".join(str(item) for item in triple) for triple in triples]

        if self._max_cache_entries <= 0:
            sentences = [question] + triple_texts
            embeddings = self._model.encode(
                sentences,
                convert_to_tensor=True,
                batch_size=16,
                show_progress_bar=False,
            )
            scores = self._util.cos_sim(embeddings, embeddings)[0, 1:]
            return [float(score.detach().cpu().item()) for score in scores]

        sid = int(space_id)
        cached_vecs: List[Optional[torch.Tensor]] = [None] * len(triple_texts)
        missing_indices: List[int] = []
        missing_texts_unique: List[str] = []
        missing_text_to_slots: dict[str, List[int]] = {}

        with self._cache_lock:
            for idx, t_text in enumerate(triple_texts):
                cache_key = (sid, t_text)
                hit = self._triple_emb_cache.get(cache_key)
                if hit is not None:
                    self._triple_emb_cache.move_to_end(cache_key)
                    cached_vecs[idx] = hit
                else:
                    missing_indices.append(idx)
                    if t_text not in missing_text_to_slots:
                        missing_text_to_slots[t_text] = []
                        missing_texts_unique.append(t_text)
                    missing_text_to_slots[t_text].append(idx)

        # 将问题与本次未命中缓存的新三元组一次性合批编码，最小化前向调用开销
        batch_sentences = [question] + missing_texts_unique
        batch_embs = self._model.encode(
            batch_sentences,
            convert_to_tensor=True,
            batch_size=16,
            show_progress_bar=False,
        )
        q_vec = self._normalize_1d(batch_embs[0])

        if missing_texts_unique:
            newly_normalized: List[Tuple[str, torch.Tensor]] = []
            for offset, t_text in enumerate(missing_texts_unique, start=1):
                norm_vec = self._normalize_1d(batch_embs[offset])
                newly_normalized.append((t_text, norm_vec))
                for slot in missing_text_to_slots[t_text]:
                    cached_vecs[slot] = norm_vec

            with self._cache_lock:
                for t_text, norm_vec in newly_normalized:
                    cache_key = (sid, t_text)
                    self._triple_emb_cache[cache_key] = norm_vec
                    self._triple_emb_cache.move_to_end(cache_key)
                    while len(self._triple_emb_cache) > self._max_cache_entries:
                        self._triple_emb_cache.popitem(last=False)

        mat = torch.stack([v for v in cached_vecs if v is not None], dim=0)
        sims = torch.mv(mat, q_vec)
        return [float(val.item()) for val in sims]
