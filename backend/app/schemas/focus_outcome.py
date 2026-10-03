"""Optional terminal plan snapshot; sync v1 bytes remain unchanged."""
from typing import Literal
from pydantic import model_validator
from app.schemas.focus import ClientId, FocusValue, PositiveId, Timestamp

PlanResult = Literal["DONE", "TODO", "IN_PROGRESS", "CANCELLED", "UNKNOWN"]
OutcomeReason = Literal["PLAN_NOT_FOUND", "PLAN_DELETED", "PLAN_ID_UNAVAILABLE", "UNRECOGNIZED_PLAN_STATUS"]


class FocusPlanOutcomeV1(FocusValue):
    outcome_version: Literal["focus-plan-outcome.v1"]
    client_session_id: ClientId
    client_updated_at: Timestamp
    plan_server_id: PositiveId | None
    observed_at: Timestamp
    result: PlanResult
    unavailable_reason: OutcomeReason | None
    source: Literal["ANDROID_TERMINAL_PLAN_SNAPSHOT"]
    mapping_version: Literal["plan-status.v1"]

    @model_validator(mode="after")
    def known_result(self):
        if (self.result == "UNKNOWN") != (self.unavailable_reason is not None):
            raise ValueError("unknown requires a reason; known results cannot have one")
        if self.result != "UNKNOWN" and self.plan_server_id is None:
            raise ValueError("known result requires plan identity")
        if self.unavailable_reason == "PLAN_ID_UNAVAILABLE" and self.plan_server_id is not None:
            raise ValueError("missing plan identity cannot contain an ID")
        return self


class FocusPlanOutcomeView(FocusValue):
    outcome_version: Literal["focus-plan-outcome.v1"]
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp
    plan_server_id: PositiveId | None
    observed_at: Timestamp | None
    result: PlanResult
    unavailable_reason: OutcomeReason | Literal["NOT_CAPTURED_IN_SYNC_V1"] | None
    source: Literal["ANDROID_TERMINAL_PLAN_SNAPSHOT"] | None
    mapping_version: Literal["plan-status.v1"] | None


class FocusPlanOutcomeSuccess(FocusValue):
    code: Literal[200]
    message: str
    data: FocusPlanOutcomeView
