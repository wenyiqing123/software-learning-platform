import hashlib
import importlib.util
import json
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch

PACKAGE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PACKAGE / "tools"))

from metrics import normalize_for_java


class BoundaryDatasetTests(unittest.TestCase):
    def test_train_script_parses_optional_init_adapter(self):
        stubs = {}
        for name in ("torch", "peft", "transformers", "fetch_model", "prepare_dataset", "training_profile"):
            stubs[name] = types.ModuleType(name)
        for name in ("LoraConfig", "PeftModel", "TaskType", "get_peft_model"):
            setattr(stubs["peft"], name, object())
        stubs["transformers"].AutoModelForMultimodalLM = object
        stubs["transformers"].AutoTokenizer = object
        stubs["fetch_model"].MODEL_DIR = PACKAGE / "base-model"
        stubs["fetch_model"].REVISION = "test-rev"
        stubs["prepare_dataset"].encode_conversation = object()
        for name in ("DEFAULT_BATCH_SIZE", "DEFAULT_GRADIENT_ACCUMULATION", "DEFAULT_EFFECTIVE_BATCH_SIZE",
                     "DEFAULT_MAX_SEQ_LEN", "MIN_FREE_VRAM_MIB", "MIN_PROBE_RESERVE_MIB", "MIN_TOTAL_VRAM_MIB",
                     "accumulation_for_batch", "batch_candidates", "supports_native_bf16",
                     "probe_memory_reserve", "require_complete_split", "validate_vram"):
            setattr(stubs["training_profile"], name, 1)
        spec = importlib.util.spec_from_file_location("isolated_train", PACKAGE / "tools" / "train.py")
        module = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, stubs):
            spec.loader.exec_module(module)
        self.assertTrue(callable(module.main))
        source = (PACKAGE / "tools" / "train.py").read_text(encoding="utf-8")
        self.assertIn("--init-adapter", source)
        self.assertIn("PeftModel.from_pretrained", source)

    def test_manifest_and_splits_are_valid_and_leak_free(self):
        boundary_dir = PACKAGE / "dataset-boundary-v1"
        manifest = json.loads((boundary_dir / "manifest.json").read_text(encoding="utf-8"))
        self.assertFalse(manifest["testDataLoaded"])
        self.assertEqual(manifest["javaStrategyVersion"], "ranked-grounded-v3")
        self.assertEqual(manifest["boundaryAugmentation"]["evalOverlapCount"], 0)

        for name, expected_sha in manifest["filesSha256"].items():
            actual_sha = hashlib.sha256((boundary_dir / name).read_bytes()).hexdigest()
            self.assertEqual(actual_sha, expected_sha)

        eval_cases = [json.loads(line) for line in (PACKAGE / "evaluation/test-cases.jsonl").read_text(encoding="utf-8").splitlines() if line]
        eval_ids = {c["id"] for c in eval_cases}
        eval_questions = {c["question"].strip() for c in eval_cases}

        train_rows = [json.loads(line) for line in (boundary_dir / "train.jsonl").read_text(encoding="utf-8").splitlines() if line]
        val_rows = [json.loads(line) for line in (boundary_dir / "validation.jsonl").read_text(encoding="utf-8").splitlines() if line]

        train_case_ids = {r["caseId"] for r in train_rows}
        val_case_ids = {r["caseId"] for r in val_rows}
        self.assertFalse(train_case_ids & eval_ids)
        self.assertFalse(val_case_ids & eval_ids)
        self.assertFalse(train_case_ids & val_case_ids)

        for row in train_rows + val_rows:
            self.assertIn(row["task"], {"EVIDENCE_SELECTION", "GROUNDED_ANSWER"})
            if row["task"] == "EVIDENCE_SELECTION":
                user_obj = json.loads(row["messages"][1]["content"])
                self.assertNotIn(user_obj["question"].strip(), eval_questions)
                asst = json.loads(row["messages"][2]["content"])
                self.assertIn(asst["status"], {"SUFFICIENT", "INSUFFICIENT", "CONFLICT"})
                if asst["status"] == "INSUFFICIENT":
                    self.assertEqual(asst["selectedIds"], [])
            else:
                sys_txt = row["messages"][0]["content"]
                meta = json.loads(sys_txt.splitlines()[-1])
                asst = json.loads(row["messages"][2]["content"])
                used = asst["usedIds"]
                ev_ids = [ev["id"] for ev in meta["selectedEvidence"]]
                self.assertEqual(set(used), set(ev_ids))
                norm_ans = normalize_for_java(asst["answer"])
                for ev in meta["selectedEvidence"]:
                    self.assertIn(normalize_for_java(ev["subject"]), norm_ans)
                    self.assertIn(normalize_for_java(ev["predicate"]), norm_ans)
                    self.assertIn(normalize_for_java(ev["object"]), norm_ans)


if __name__ == "__main__":
    unittest.main()
