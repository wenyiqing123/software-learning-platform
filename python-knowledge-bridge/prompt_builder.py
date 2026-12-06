from __future__ import annotations

from typing import Iterable, Sequence


# This is intentionally kept equivalent to make_qa4ft.py's prompt_template.
# Do not add a new system instruction here: Java receives this prompt verbatim.
def build_original_prompt(
    question: str,
    triples: Sequence[Sequence[str]],
    scores: Sequence[float],
    is_sort: bool = True,
    is_score: bool = True,
) -> str:
    combined = list(zip(triples, scores))

    if is_sort:
        # Preserve the original project's ordering behavior (ascending score).
        combined = sorted(combined, key=lambda item: item[1], reverse=False)

    formatted_triples = []
    for triple, score in combined:
        triple_list = [str(item) for item in triple]
        if is_score:
            formatted_triples.append(triple_list + [f"与问题相关性{float(score):.4f}"])
        else:
            formatted_triples.append(triple_list)

    if is_score:
        prefix = "根据提供的三元组，参考它们与问题的相关性回答问题。"
        triples_str = "[" + ", ".join(str(item) for item in formatted_triples) + "]"
        return (
            f"{prefix} 三元组：{triples_str} 。根据这些三元组，参考其与问题的相关性，"
            f"回答问题： 问题：{question} 答案："
        )

    triples_str = ", ".join(str(item) for item in formatted_triples)
    return f"。根据这些三元组，回答问题。三元组：{triples_str} 问题：{question} 答案："