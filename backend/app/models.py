from __future__ import annotations

from typing import Any, Dict, List, Literal, Optional
from pydantic import BaseModel, Field, HttpUrl


# ---- Chat ----

class ChatMessage(BaseModel):
    role: Literal["system", "user", "assistant"]
    content: str = Field(..., min_length=1, max_length=20000)


class ChatRequest(BaseModel):
    messages: List[ChatMessage]
    provider: Optional[str] = None  # "openai" | "openrouter"
    model: Optional[str] = None
    language: Literal["en", "sq"] = "en"
    temperature: float = Field(0.2, ge=0.0, le=2.0)
    max_tokens: int = Field(1024, ge=64, le=4096)
    stream: bool = False

    def __init__(self, **data: Any):
        super().__init__(**data)
        if not self.messages:
            raise ValueError("messages must not be empty")


class ChatResponse(BaseModel):
    reply: str
    provider: str
    model: str
    language: str


# ---- Config / models ----

class ModelInfo(BaseModel):
    id: str
    name: str
    context_window: Optional[int] = None
    is_free: bool = False
    supports_streaming: bool = True
    max_tokens: int = 4096


class ProviderInfo(BaseModel):
    id: str
    name: str
    configured: bool
    default_model: str
    models: List[str]
    model_catalog: List[ModelInfo] = Field(default_factory=list)
    catalog_source: str = "static"


class ConfigResponse(BaseModel):
    app: str
    env: str
    default_provider: str
    default_model: str
    providers: List[ProviderInfo]
    backend_auth_required: bool


class ModelsResponse(BaseModel):
    provider: str
    configured: bool
    default_model: str
    source: str
    models: List[ModelInfo]


class ErrorDetail(BaseModel):
    code: str
    message: str
    retry_after: Optional[int] = None


# ---- Code analysis ----

class AnalyzeRequest(BaseModel):
    code: str = Field(..., min_length=1, max_length=200000)
    language: Literal["php", "python", "javascript", "html", "css"]
    filename: Optional[str] = None


class Finding(BaseModel):
    rule_id: str
    severity: Literal["info", "low", "medium", "high", "critical"]
    line: Optional[int] = None
    message: str
    recommendation: str
    snippet: Optional[str] = None


class AnalyzeResponse(BaseModel):
    language: str
    summary: str
    findings: List[Finding]
    report_id: Optional[str] = None


class AiAnalyzeResponse(BaseModel):
    """Response for AI-augmented code review (POST /api/v1/analyze/ai)."""
    language: str
    summary: str  # rule-based summary (unchanged behavior)
    findings: List[Finding]
    ai_summary: str
    provider: str
    model: str
    report_id: Optional[str] = None


# ---- Web scan ----

class ScanRequest(BaseModel):
    url: HttpUrl
    authorized: bool = Field(..., description="Must be true. Confirms you own or have permission to test the target.")
    checks: List[str] = Field(default_factory=lambda: ["headers", "tls", "cookies", "info"])

    def __init__(self, **data: Any):
        super().__init__(**data)
        if self.authorized is not True:
            raise ValueError("authorized must be true. Only scan targets you own or have explicit permission to test.")


class ScanResponse(BaseModel):
    url: str
    authorized: bool
    score: int
    summary: str
    findings: List[Finding]
    report_id: Optional[str] = None


# ---- Tool run analysis (F5) ----

class ToolAnalyzeRequest(BaseModel):
    tool: str = Field(..., min_length=1, max_length=40)
    target: str = Field(..., min_length=1, max_length=253)
    exit_code: int = Field(0, ge=0, le=255)
    output: str = Field(..., min_length=1, max_length=200000)
    language: Literal["en", "sq"] = "en"


class ToolAnalyzeResponse(BaseModel):
    tool: str
    target: str
    exit_code: int
    ai_summary: str
    provider: str
    model: str
    report_id: Optional[str] = None


# ---- Reports ----

class Report(BaseModel):
    id: str
    type: Literal["analyze", "scan", "tool_run"]
    created_at: str
    target: str
    summary: str
    payload: Dict[str, Any]


class ReportListResponse(BaseModel):
    items: List[Report]
