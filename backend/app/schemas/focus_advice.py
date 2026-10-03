"""User actions reference verified candidates, never arbitrary model advice."""
from typing import Annotated, Literal
from pydantic import Field
from app.schemas.focus import FocusValue, ClientId, PositiveId, Timestamp
from app.schemas.focus_report import FocusReportScope

Digest = Annotated[str, Field(strict=True, pattern=r"^[0-9a-f]{64}$")]


class FocusAdviceCreate(FocusValue):
    request_id: ClientId
    scope: FocusReportScope
    report_version: Literal["focus-tag-report.v1"]
    policy_version: Literal["m8f-f5-advice-v1"]
    cohort_digest: Digest
    candidate_id: Digest


class FocusAdviceDecision(FocusValue):
    request_id: ClientId
    decision: Literal["ACCEPTED", "IGNORED"]


class FocusAdviceApplication(FocusValue):
    request_id: ClientId
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp
