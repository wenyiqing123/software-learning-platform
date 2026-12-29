from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, FrozenSet, Optional

# 仅允许受控增量写入多学科课程图空间（space_id = 3）；space 1 与 space 2 永久锁定只读
WRITABLE_GRAPH_SPACES: FrozenSet[int] = frozenset({3})


@dataclass(frozen=True)
class Settings:
    """独立内置的知识图谱检索与声纹克隆 TTS 服务配置。"""

    bridge_root: Path
    project_root: Path
    nebula_host: str
    nebula_port: int
    nebula_account: str
    nebula_password: str
    scoring_model_path: Path
    scoring_device: str
    default_space_id: int
    host: str
    port: int
    entity_cache_seconds: int
    provenance_sidecar_path: Optional[Path] = None
    provenance_sidecars: Dict[int, Path] = field(default_factory=dict)
    runtime_space3_sidecar_path: Optional[Path] = None
    writable_space_ids: FrozenSet[int] = WRITABLE_GRAPH_SPACES
    internal_token: str = ""
    hybrid_ppr_enabled: bool = True
    scoring_cache_size: int = 2048
    hybrid_ppr_passage_weight: float = 0.05
    hybrid_ppr_recognition_filter: bool = True
    dual_level_community_enabled: bool = True
    dual_level_max_communities: int = 3
    nebula_session_pool_size: int = 4

    @classmethod
    def from_env(cls) -> "Settings":
        bridge_root = Path(__file__).resolve().parent
        # 默认直接指向本目录内置的 nebula/ 与 models/scoring-model/，实现完全项目隔离
        default_project_root = bridge_root
        project_root_env = os.getenv("BRIDGE_GRAPH_ROOT") or os.getenv("MECHA_QA_PROJECT_ROOT")
        project_root = Path(project_root_env).resolve() if project_root_env else default_project_root.resolve()
        default_model = bridge_root / "models" / "scoring-model"
        default_provenance = bridge_root / "nebula" / "space2_provenance.json"
        provenance_env = os.getenv("PROVENANCE_SIDECAR_PATH")
        provenance_path = Path(provenance_env).resolve() if provenance_env else default_provenance.resolve()
        space3_env = os.getenv("PROVENANCE_SIDECAR_SPACE3_PATH")
        space3_path = Path(space3_env).resolve() if space3_env else (bridge_root / "nebula" / "space3_provenance.json").resolve()
        runtime_space3_env = os.getenv("PROVENANCE_RUNTIME_SPACE3_PATH")
        runtime_space3_path = (
            Path(runtime_space3_env).resolve()
            if runtime_space3_env
            else (bridge_root / "nebula" / "space3_runtime_provenance.json").resolve()
        )
        internal_token = (os.getenv("PYTHON_BRIDGE_INTERNAL_TOKEN") or "").strip()
        ppr_env = (os.getenv("BRIDGE_HYBRID_PPR_ENABLED") or "true").strip().lower()
        hybrid_ppr_enabled = ppr_env not in {"0", "false", "no", "off"}
        try:
            scoring_cache_size = max(0, int(os.getenv("BRIDGE_SCORING_CACHE_SIZE", "2048")))
        except ValueError:
            scoring_cache_size = 2048
        try:
            hybrid_ppr_passage_weight = max(0.0, float(os.getenv("HYBRID_PPR_PASSAGE_WEIGHT", "0.05")))
        except ValueError:
            hybrid_ppr_passage_weight = 0.05
        recog_env = (os.getenv("HYBRID_PPR_RECOGNITION_FILTER") or "true").strip().lower()
        hybrid_ppr_recognition_filter = recog_env not in {"0", "false", "no", "off"}
        dual_env = (os.getenv("BRIDGE_DUAL_LEVEL_COMMUNITY_ENABLED") or "true").strip().lower()
        dual_level_community_enabled = dual_env not in {"0", "false", "no", "off"}
        try:
            dual_level_max_communities = max(1, min(6, int(os.getenv("BRIDGE_DUAL_LEVEL_MAX_COMMUNITIES", "3"))))
        except ValueError:
            dual_level_max_communities = 3
        try:
            nebula_session_pool_size = max(1, min(8, int(os.getenv("BRIDGE_NEBULA_SESSION_POOL_SIZE", "4"))))
        except ValueError:
            nebula_session_pool_size = 4

        return cls(
            bridge_root=bridge_root,
            project_root=project_root,
            nebula_host=os.getenv("NEBULA_HOST", "localhost"),
            nebula_port=int(os.getenv("NEBULA_PORT", "9669")),
            nebula_account=os.getenv("NEBULA_ACCOUNT", "root"),
            nebula_password=os.getenv("NEBULA_PASSWORD", "nebula"),
            scoring_model_path=Path(os.getenv("SCORING_MODEL_PATH", str(default_model))).resolve(),
            scoring_device=os.getenv("SCORING_DEVICE", "cpu"),
            default_space_id=int(os.getenv("NEBULA_SPACE_ID", "1")),
            host=os.getenv("BRIDGE_HOST", "127.0.0.1"),
            port=int(os.getenv("BRIDGE_PORT", "8999")),
            entity_cache_seconds=int(os.getenv("ENTITY_CACHE_SECONDS", "300")),
            provenance_sidecar_path=provenance_path,
            provenance_sidecars={
                2: provenance_path,
                3: space3_path,
            },
            runtime_space3_sidecar_path=runtime_space3_path,
            writable_space_ids=WRITABLE_GRAPH_SPACES,
            internal_token=internal_token,
            hybrid_ppr_enabled=hybrid_ppr_enabled,
            scoring_cache_size=scoring_cache_size,
            hybrid_ppr_passage_weight=hybrid_ppr_passage_weight,
            hybrid_ppr_recognition_filter=hybrid_ppr_recognition_filter,
            dual_level_community_enabled=dual_level_community_enabled,
            dual_level_max_communities=dual_level_max_communities,
            nebula_session_pool_size=nebula_session_pool_size,
        )