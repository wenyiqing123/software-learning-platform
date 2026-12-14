from __future__ import annotations

from typing import List, Optional, Union

from pydantic import BaseModel, Field


def to_camel(value: str) -> str:
    parts = value.split("_")
    return parts[0] + "".join(part[:1].upper() + part[1:] for part in parts[1:])


class CamelModel(BaseModel):
    class Config:
        alias_generator = to_camel
        allow_population_by_field_name = True


class RetrieveRequest(CamelModel):
    question: str = Field(..., min_length=1, description="用户原始问题")
    entities: Optional[List[str]] = Field(default=None, description="可选的外部实体候选")
    history_entities: List[str] = Field(default_factory=list, description="上一轮已经确认的实体")
    history_messages: List[str] = Field(default_factory=list, description="最近几轮对话文本")
    relation: Optional[str] = Field(default=None, description="可选的关系名称")
    space_id: Optional[int] = Field(default=None, ge=1)
    top_k: int = Field(default=20, ge=0, le=200, description="0 表示不截断")


class EntityHit(CamelModel):
    raw_text: str
    canonical_name: str
    source: str
    confidence: float = Field(ge=0.0, le=1.0)


class TripleQualifier(CamelModel):
    kind: str
    text: str


class TripleProvenance(CamelModel):
    source_document: Optional[str] = None
    section: Optional[str] = None
    slide_numbers: List[int] = Field(default_factory=list)
    evidence_quote: Optional[str] = None
    qualifiers: List[TripleQualifier] = Field(default_factory=list)
    subject_id: Optional[str] = None
    subject_name: Optional[str] = None


class TripleHit(CamelModel):
    subject: str
    predicate: str
    object: str
    score: float
    provenance: Optional[TripleProvenance] = None


class RetrieveResponse(CamelModel):
    question: str
    entities: List[EntityHit]
    triples: List[TripleHit]
    prompt: str
    has_evidence: bool
    prompt_template: str = "make_qa4ft.prompt_template"


class TtsSynthesizeRequest(CamelModel):
    text: str = Field(..., min_length=1, max_length=500, description="待合成文本")
    voice: Optional[str] = Field(default=None, max_length=64, description="TTS 音色")
    rate: Optional[Union[str, float]] = Field(default=None, description="语速倍率或百分比")


class ParsedFileItem(CamelModel):
    id: str
    name: str
    extension: str
    category: str
    mime_type: str
    size_bytes: int
    char_count: int
    truncated: bool
    summary_hint: str
    extracted_text: str
    image_data_url: Optional[str] = None


class ParseFilesResponse(CamelModel):
    files: List[ParsedFileItem]
