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


class CommunityHit(CamelModel):
    community_id: str
    title: str
    hub_entities: List[str] = Field(default_factory=list)
    key_relations: List[str] = Field(default_factory=list)
    triple_count: int = 0
    score: float = 0.0
    summary: str = ""


class RetrieveResponse(CamelModel):
    question: str
    entities: List[EntityHit]
    triples: List[TripleHit]
    prompt: str
    has_evidence: bool
    prompt_template: str = "make_qa4ft.prompt_template"
    community_summaries: List[CommunityHit] = Field(default_factory=list)
    retrieval_level: str = "LOW_LEVEL"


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


class PptSlideItem(CamelModel):
    slide_no: int = Field(..., ge=1)
    title: str = ""
    body_text: str = ""
    notes_text: str = ""
    char_count: int = Field(default=0, ge=0)


class ParsePptxSlidesResponse(CamelModel):
    filename: str
    total_slides: int = Field(..., ge=0)
    parsed_slides: int = Field(..., ge=0)
    truncated: bool = False
    slides: List[PptSlideItem]


class TripleUpsertItem(CamelModel):
    subject: str = Field(..., min_length=1, max_length=200)
    predicate: str = Field(..., min_length=1, max_length=120)
    object: str = Field(..., min_length=1, max_length=200)
    source_document: Optional[str] = Field(default=None, max_length=255)
    section: Optional[str] = Field(default=None, max_length=200)
    slide_numbers: List[int] = Field(default_factory=list)
    evidence_quote: Optional[str] = Field(default=None, max_length=500)
    subject_name: Optional[str] = Field(default=None, max_length=120)


class TriplesUpsertRequest(CamelModel):
    space_id: int = Field(..., ge=1)
    subject_name: Optional[str] = Field(default=None, max_length=120)
    triples: List[TripleUpsertItem] = Field(..., min_items=1, max_items=500)


class FailedTripleItem(CamelModel):
    subject: str = ""
    predicate: str = ""
    object: str = ""
    reason: str


class TriplesUpsertResponse(CamelModel):
    space_id: int
    inserted_vertices: int
    inserted_edges: int
    skipped_duplicates: int
    failed_items: List[FailedTripleItem] = Field(default_factory=list)
    affected_entities: List[str] = Field(default_factory=list)


class GraphSnapshotResponse(CamelModel):
    space_id: int
    entity_count: int
    triple_count: int
    entities: List[str] = Field(default_factory=list)
    triples: List[List[str]] = Field(default_factory=list)
