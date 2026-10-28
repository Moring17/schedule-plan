"""QQ wire models keep private upstream fields out of the App response."""
from typing import Literal, Annotated

from pydantic import BaseModel, ConfigDict, Field, StrictBool, StrictInt, StringConstraints, model_validator, field_validator

Version = Annotated[StrictInt, Field(ge=1, le=9007199254740991)]
Scope = Annotated[str, StringConstraints(pattern=r'^(private|group):[0-9]{5,12}$', strict=True)]
Word = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=20, strict=True)]
Name = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=120, strict=True)]


class PatchModel(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)

    @model_validator(mode='after')
    def validate_changes(self):
        if not self.model_fields_set - {'version'} or any(getattr(self, name) is None for name in self.model_fields_set):
            raise ValueError('INVALID_FIELD')
        return self


class SettingsPatch(PatchModel):
    replyPaused: StrictBool | None = None
    extractionEnabled: StrictBool | None = None
    workingEnabled: StrictBool | None = None
    imageReadingEnabled: StrictBool | None = None


class FeaturesPatch(PatchModel):
    conversationMemory: StrictBool | None = None
    personaMemory: StrictBool | None = None
    relationships: StrictBool | None = None
    natural: StrictBool | None = None
    probability: StrictBool | None = None
    shadow: StrictBool | None = None

    @model_validator(mode='after')
    def exclusive_modes(self):
        if self.probability and self.shadow:
            raise ValueError('INVALID_UPGRADE_CONFIG')
        return self


class PolicyPatch(PatchModel):
    nicknames: Annotated[list[Word], Field(max_length=30)] | None = None
    keywords: Annotated[list[Word], Field(max_length=30)] | None = None
    debounceMs: Annotated[StrictInt, Field(ge=0, le=3000)] | None = None
    maxWaitMs: Annotated[StrictInt, Field(ge=1000, le=10000)] | None = None
    followupSeconds: Annotated[StrictInt, Field(ge=45, le=90)] | None = None
    followupTurns: Annotated[StrictInt, Field(ge=1, le=3)] | None = None
    followupMaxSeconds: Annotated[StrictInt, Field(ge=60, le=300)] | None = None
    cooldownSeconds: Annotated[StrictInt, Field(ge=0, le=3600)] | None = None
    maxPerHour: Annotated[StrictInt, Field(ge=1, le=30)] | None = None
    maxPerDay: Annotated[StrictInt, Field(ge=1, le=200)] | None = None
    maxTokensPerDay: Annotated[StrictInt, Field(ge=4096, le=4194304)] | None = None
    inputTokens: Annotated[StrictInt, Field(ge=4096, le=32768)] | None = None
    outputTokens: Annotated[StrictInt, Field(ge=256, le=4096)] | None = None

    @model_validator(mode='after')
    def valid_windows(self):
        if self.maxWaitMs is not None and self.debounceMs is not None and self.maxWaitMs < self.debounceMs:
            raise ValueError('INVALID_UPGRADE_CONFIG')
        if self.followupMaxSeconds is not None and self.followupSeconds is not None and self.followupMaxSeconds < self.followupSeconds:
            raise ValueError('INVALID_UPGRADE_CONFIG')
        return self


class UpgradePatch(PatchModel):
    version: Version
    enabled: StrictBool | None = None
    conversations: Annotated[list[Scope], Field(max_length=30)] | None = None
    features: FeaturesPatch | None = None
    policy: PolicyPatch | None = None

    @model_validator(mode='after')
    def unique_scope(self):
        if self.conversations is not None and len(set(self.conversations)) != len(self.conversations):
            raise ValueError('INVALID_UPGRADE_CONFIG')
        return self


class TargetPatch(PatchModel):
    version: Version
    name: Name | None = None
    enabled: StrictBool | None = None
    paused: StrictBool | None = None
    historyLimit: Annotated[StrictInt, Field(ge=10, le=200)] | None = None


class AutoPatch(PatchModel):
    version: Version
    enabled: StrictBool | None = None
    keywords: Annotated[list[Word], Field(max_length=30)] | None = None
    activeSeconds: Annotated[StrictInt, Field(ge=60, le=900)] | None = None
    initialMessages: Annotated[StrictInt, Field(ge=2, le=100)] | None = None
    recheckMessages: Annotated[StrictInt, Field(ge=1, le=100)] | None = None
    recheckSeconds: Annotated[StrictInt, Field(ge=10, le=600)] | None = None
    lookbackMinutes: Annotated[StrictInt, Field(ge=5, le=60)] | None = None
    historyLimit: Annotated[StrictInt, Field(ge=15, le=200)] | None = None
    maxBytes: Annotated[StrictInt, Field(ge=65536, le=4194304)] | None = None
    modelCooldownSeconds: Annotated[StrictInt, Field(ge=60, le=3600)] | None = None
    maxPerHour: Annotated[StrictInt, Field(ge=1, le=30)] | None = None
    maxPerDay: Annotated[StrictInt, Field(ge=1, le=200)] | None = None
    inputTokens: Annotated[StrictInt, Field(ge=8192, le=32768)] | None = None


class ContextPatch(PatchModel):
    contextTokens: StrictInt

    @field_validator('contextTokens')
    @classmethod
    def supported_capacity(cls, value):
        if value not in (32768, 65536, 131072, 262144):
            raise ValueError('INVALID_CONTEXT_CONFIG')
        return value


class WireModel(BaseModel):
    model_config = ConfigDict(extra='ignore', strict=True, allow_inf_nan=False)


class SettingsView(WireModel):
    replyPaused: StrictBool
    extractionEnabled: StrictBool
    workingEnabled: StrictBool
    imageReadingEnabled: StrictBool


class FeaturesView(WireModel):
    conversationMemory: StrictBool
    personaMemory: StrictBool
    relationships: StrictBool
    natural: StrictBool
    probability: StrictBool
    shadow: StrictBool


class PolicyView(WireModel):
    nicknames: list[str]
    keywords: list[str]
    debounceMs: StrictInt
    maxWaitMs: StrictInt
    followupSeconds: StrictInt
    followupTurns: StrictInt
    followupMaxSeconds: StrictInt
    cooldownSeconds: StrictInt
    maxPerHour: StrictInt
    maxPerDay: StrictInt
    maxTokensPerDay: StrictInt
    inputTokens: StrictInt
    outputTokens: StrictInt


class UpgradeView(WireModel):
    version: StrictInt = Field(ge=1, le=9007199254740991)
    enabled: StrictBool
    conversations: list[str]
    features: FeaturesView
    policy: PolicyView


class TargetView(WireModel):
    key: str
    kind: Literal['private', 'group']
    target_id: str
    name: str
    enabled: StrictBool
    paused: StrictBool
    removed: StrictBool
    version: StrictInt
    auto_enabled: StrictBool
    history_limit: StrictInt


class AccessView(WireModel):
    items: list[TargetView]
    global_settings: SettingsView = Field(alias='global')


class GatewayView(WireModel):
    connected: StrictBool
    online: StrictBool


class RuntimeView(WireModel):
    gateway: GatewayView
    busy: StrictBool
    globalBusy: StrictBool
    lastError: str | None = None
    memoryError: str | None = None
    historyError: str | None = None


class AutoConfigView(WireModel):
    version: StrictInt
    enabled: StrictBool
    keywords: list[str]
    activeSeconds: StrictInt
    initialMessages: StrictInt
    recheckMessages: StrictInt
    recheckSeconds: StrictInt
    lookbackMinutes: StrictInt
    historyLimit: StrictInt
    maxBytes: StrictInt
    modelCooldownSeconds: StrictInt
    maxPerHour: StrictInt
    maxPerDay: StrictInt
    inputTokens: StrictInt


class AutoCallView(WireModel):
    status: Literal['queued', 'completed', 'failed', 'cancelled', 'silent', 'sent', 'reserved', 'interrupted']
    calls: StrictInt
    promptTokens: StrictInt | None = None
    completionTokens: StrictInt | None = None


class AutoStatsView(WireModel):
    observed: StrictInt
    recent: StrictInt
    newMessages: StrictInt
    nextCheckAt: StrictInt | None = None
    calls: list[AutoCallView]


class AutoView(WireModel):
    config: AutoConfigView
    stats: AutoStatsView


class ContextConfigView(WireModel):
    contextTokens: StrictInt
    outputTokens: StrictInt
    headroomTokens: StrictInt
    pressureRatio: float
    retainRatio: float
    memoryTokens: StrictInt
    archiveTokens: StrictInt


class ContextView(WireModel):
    config: ContextConfigView


class BudgetView(AutoCallView):
    tokens: StrictInt | None = None


class WindowView(WireModel):
    remaining: StrictInt
    expires: StrictInt
    hardEnd: StrictInt


class ParticipationState(WireModel):
    pending: StrictInt
    window: WindowView | None


class ParticipationView(WireModel):
    enabled: StrictBool
    features: FeaturesView
    participation: ParticipationState
    budget: list[BudgetView]
