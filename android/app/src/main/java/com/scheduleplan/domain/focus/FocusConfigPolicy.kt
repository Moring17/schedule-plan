package com.scheduleplan.domain.focus

import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Tag

object FocusConfigPolicy {
    const val MIN_CUSTOM_MINUTES = 1
    const val MAX_CUSTOM_MINUTES = 480

    fun eligiblePlans(plans: List<Plan>): List<Plan> = plans.filter(::isPlanEligible)

    fun isPlanEligible(plan: Plan): Boolean =
        plan.deletedAt == null &&
            plan.status != PlanStatus.COMPLETED &&
            plan.status != PlanStatus.CANCELLED

    fun recommendTag(plan: Plan?, tags: List<Tag>): Tag? {
        if (plan == null || tags.isEmpty()) return null
        val tagsById = tags.associateBy(Tag::id)
        plan.tags.firstNotNullOfOrNull { tagsById[it.id] }?.let { return it }

        val searchableText = "${plan.title}\n${plan.description}".lowercase()
        return tags.firstOrNull { tag ->
            val normalizedName = tag.name.trim().lowercase()
            normalizedName.isNotEmpty() && searchableText.contains(normalizedName)
        }
    }

    fun findDuplicateTag(name: String, tags: List<Tag>): Tag? {
        val normalizedName = name.trim()
        if (normalizedName.isEmpty()) return null
        return tags.firstOrNull { it.name.trim().equals(normalizedName, ignoreCase = true) }
    }

    fun durationSeconds(
        option: FocusDurationOption,
        customMinutes: String
    ): Long? {
        val minutes = option.presetMinutes ?: customMinutes.toIntOrNull()
        return minutes
            ?.takeIf { it in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES }
            ?.times(60L)
    }

    fun prepareStart(
        selectedPlanId: Long?,
        selectedTagId: Long?,
        durationOption: FocusDurationOption,
        customMinutes: String,
        plans: List<Plan>,
        tags: List<Tag>,
        hasActiveSession: Boolean
    ): FocusConfigResult {
        if (hasActiveSession) return FocusConfigResult.ActiveSessionExists
        val planId = selectedPlanId ?: return FocusConfigResult.PlanRequired
        val plan = plans.firstOrNull { it.id == planId }
            ?: return FocusConfigResult.PlanNotEligible
        if (!isPlanEligible(plan)) return FocusConfigResult.PlanNotEligible

        val tagId = selectedTagId ?: return FocusConfigResult.TagRequired
        if (tags.none { it.id == tagId }) return FocusConfigResult.TagNotFound

        val targetDurationSec = durationSeconds(durationOption, customMinutes)
            ?: return FocusConfigResult.InvalidDuration
        return FocusConfigResult.Ready(
            FocusStartRequest(
                planId = planId,
                mainTagId = tagId,
                targetDurationSec = targetDurationSec
            )
        )
    }
}
