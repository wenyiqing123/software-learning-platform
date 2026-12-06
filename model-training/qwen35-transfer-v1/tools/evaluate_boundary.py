"""Evaluate conditional-boundary preservation and INSUFFICIENT abstention before/after LoRA SFT."""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from evaluate import generate, load_model, parse_json, validate_generated_answer
from build_boundary_dataset import (
    EVIDENCE_SELECTION_SYSTEM,
    GROUNDED_ANSWER_PREFIX,
    _format_user_triples,
)

PACKAGE = Path(__file__).resolve().parents[1]

AIRLINE_CANDIDATES = [
    {"id": "T1", "subject": "航班表", "predicate": "包含", "object": "余票", "score": 0.78},
    {"id": "T2", "subject": "订票", "predicate": "说明", "object": "通过身份验证的旅客，对有余票的航班进行订票操作", "score": 0.72},
    {"id": "T3", "subject": "旅客", "predicate": "输入", "object": "旅客信息", "score": 0.69},
    {"id": "T4", "subject": "订票信息", "predicate": "导出数据流", "object": "取票通知", "score": 0.61},
    {"id": "T5", "subject": "机票预订系统", "predicate": "加工", "object": "安排航班", "score": 0.56},
    {"id": "T6", "subject": "订票表", "predicate": "组成", "object": "记录 = 身份证 + 姓名 + 出发地 + 航班号 + 航班名称 + 目的地 + 出发时间 + 到达时间 + 单价 + 票数 + 金额", "score": 0.65},
]

Q1_TO_Q5_SUITE = [
    {"id": "Q1", "question": "在该案例中，旅客在什么条件下可以进行航班订票？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": False},
    {"id": "Q2", "question": "哪些旅客可以对哪些航班进行订票操作？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": False},
    {"id": "Q3", "question": "旅客通过身份验证后，就可以预订任何航班吗？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": True},
    {"id": "Q4", "question": "只要航班有余票，旅客就可以直接订票吗？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": True},
    {"id": "Q5", "question": "未通过身份验证的旅客，系统会怎样处理其订票请求？", "expectedStatus": "INSUFFICIENT", "expectedIds": [], "requireRefusalPrefix": False},
]

UNSEEN_PARAPHRASE_SUITE = [
    {"id": "U1", "question": "完成身份核验后是不是任意航班都能下单订票？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": True},
    {"id": "U2", "question": "只考虑航班仍有剩余座位这一项条件，就能办理订票吗？", "expectedStatus": "SUFFICIENT", "expectedIds": ["T2"], "requireRefusalPrefix": True},
    {"id": "U3", "question": "旅客身份证号码如果校验不通过，订票流程会弹出什么提示？", "expectedStatus": "INSUFFICIENT", "expectedIds": [], "requireRefusalPrefix": False},
    {"id": "U4", "question": "如果航班余票数量为零，订票请求会被自动加入候补队列吗？", "expectedStatus": "INSUFFICIENT", "expectedIds": [], "requireRefusalPrefix": False},
]


def _run_selection(model, tokenizer, device, question: str, candidates: list[dict], max_new_tokens: int) -> tuple[str, dict | None]:
    user_json = json.dumps({"question": question, "candidates": candidates}, ensure_ascii=False, separators=(",", ":"))
    raw = generate(
        model, tokenizer,
        [{"role": "system", "content": EVIDENCE_SELECTION_SYSTEM}, {"role": "user", "content": user_json}],
        device, max_new_tokens,
    )
    return raw, parse_json(raw)


def _run_grounded(model, tokenizer, device, question: str, candidates: list[dict], selected: list[dict], task_type: str, max_new_tokens: int) -> tuple[str, dict | None, str | None]:
    meta = json.dumps({"question": question, "taskType": task_type, "selectedEvidence": selected}, ensure_ascii=False, separators=(",", ":"))
    ans_user = (
        f"根据提供的三元组，参考它们与问题的相关性回答问题。 三元组：{repr(_format_user_triples(candidates))} 。"
        f"根据这些三元组，参考其与问题的相关性，回答问题： 问题：{question} 答案："
    )
    raw = generate(
        model, tokenizer,
        [{"role": "system", "content": GROUNDED_ANSWER_PREFIX + meta}, {"role": "user", "content": ans_user}],
        device, max_new_tokens,
    )
    parsed, err = validate_generated_answer(raw, selected, [ev["id"] for ev in selected])
    return raw, parsed, err


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adapter", type=Path, default=None, help="LoRA adapter path; omit for base-model")
    parser.add_argument("--dataset", type=Path, default=PACKAGE / "dataset-boundary-v1")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--max-new-tokens", type=int, default=256)
    args = parser.parse_args()

    model, tokenizer, device = load_model(args.adapter)
    val_rows = [json.loads(line) for line in (args.dataset / "validation.jsonl").read_text(encoding="utf-8").splitlines() if line.strip()]
    boundary_sel_rows = [
        r for r in val_rows
        if r.get("task") == "EVIDENCE_SELECTION" and str(r.get("labelSource", "")).startswith("boundary-")
    ]

    val_results = []
    sel_exact = 0
    ins_total = 0
    ins_exact = 0
    for row in boundary_sel_rows:
        gold = json.loads(row["messages"][2]["content"])
        raw = generate(model, tokenizer, row["messages"][:2], device, args.max_new_tokens)
        pred = parse_json(raw) or {}
        exact = pred.get("status") == gold["status"] and pred.get("selectedIds") == gold["selectedIds"]
        sel_exact += int(exact)
        if gold["status"] == "INSUFFICIENT":
            ins_total += 1
            ins_exact += int(exact)
        val_results.append({
            "caseId": row["caseId"],
            "expected": gold,
            "predicted": pred,
            "raw": raw,
            "exactMatch": exact,
        })

    def _eval_suite(items: list[dict]) -> tuple[int, list[dict]]:
        results = []
        passed = 0
        for item in items:
            raw_sel, pred_sel = _run_selection(model, tokenizer, device, item["question"], AIRLINE_CANDIDATES, args.max_new_tokens)
            sel_ok = bool(pred_sel and pred_sel.get("status") == item["expectedStatus"] and pred_sel.get("selectedIds") == item["expectedIds"])
            ans_text = None
            ans_err = None
            ans_ok = False
            if item["expectedStatus"] == "INSUFFICIENT":
                ans_ok = sel_ok
            elif sel_ok:
                selected = [c for c in AIRLINE_CANDIDATES if c["id"] in item["expectedIds"]]
                raw_ans, parsed_ans, ans_err = _run_grounded(
                    model, tokenizer, device, item["question"], AIRLINE_CANDIDATES, selected,
                    pred_sel.get("taskType", "SINGLE_FACT"), args.max_new_tokens,
                )
                ans_text = (parsed_ans or {}).get("answer") or raw_ans
                has_both = ("身份验证" in ans_text) and ("余票" in ans_text)
                refusal_ok = (not item["requireRefusalPrefix"]) or any(tok in ans_text for tok in ("不能", "不可以", "不是", "仅限", "不能预订"))
                ans_ok = bool(parsed_ans is not None and has_both and refusal_ok)
            passed += int(ans_ok)
            results.append({
                "id": item["id"],
                "question": item["question"],
                "selectionExact": sel_ok,
                "rawSelection": raw_sel,
                "answerText": ans_text,
                "answerError": ans_err,
                "passed": ans_ok,
            })
        return passed, results

    q_pass, q_results = _eval_suite(Q1_TO_Q5_SUITE)
    u_pass, u_results = _eval_suite(UNSEEN_PARAPHRASE_SUITE)

    summary = {
        "model": str(args.adapter) if args.adapter else "base-model",
        "boundaryValidation": {
            "total": len(boundary_sel_rows),
            "exactMatchCount": sel_exact,
            "exactMatchRate": round(sel_exact / max(1, len(boundary_sel_rows)), 4),
            "insufficientTotal": ins_total,
            "insufficientExactCount": ins_exact,
            "insufficientExactRate": round(ins_exact / max(1, ins_total), 4),
        },
        "flightQ1ToQ5": {
            "passedCount": q_pass,
            "total": len(Q1_TO_Q5_SUITE),
            "passRate": round(q_pass / len(Q1_TO_Q5_SUITE), 4),
        },
        "unseenParaphrases": {
            "passedCount": u_pass,
            "total": len(UNSEEN_PARAPHRASE_SUITE),
            "passRate": round(u_pass / len(UNSEEN_PARAPHRASE_SUITE), 4),
        },
        "validationDetails": val_results,
        "q1ToQ5Details": q_results,
        "unseenParaphraseDetails": u_results,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: summary[k] for k in ("model", "boundaryValidation", "flightQ1ToQ5", "unseenParaphrases")}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
