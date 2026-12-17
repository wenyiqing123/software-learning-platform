from __future__ import annotations

from typing import List, Sequence

from config import Settings


class SemanticScorer:
    def __init__(self, settings: Settings):
        self.settings = settings
        self._model = None
        self._util = None

    def _ensure_model(self):
        if self._model is not None:
            return

        from sentence_transformers import SentenceTransformer, util

        model_path = str(self.settings.scoring_model_path)
        if self.settings.scoring_device == "auto":
            self._model = SentenceTransformer(model_path)
        else:
            self._model = SentenceTransformer(model_path, device=self.settings.scoring_device)
        self._util = util

    def score(self, question: str, triples: Sequence[Sequence[str]]) -> List[float]:
        if not triples:
            return []

        self._ensure_model()
        triple_texts = [" ".join(str(item) for item in triple) for triple in triples]
        sentences = [question] + triple_texts
        embeddings = self._model.encode(
            sentences,
            convert_to_tensor=True,
            batch_size=16,
            show_progress_bar=False,
        )
        scores = self._util.cos_sim(embeddings, embeddings)[0, 1:]
        return [float(score.detach().cpu().item()) for score in scores]