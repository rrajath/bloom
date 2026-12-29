package com.rrajath.grove.org

/**
 * Every date a heading's Dates screen manages: SCHEDULED, DEADLINE and the
 * dedicated active-timestamp line (events). Passed as one value from the
 * screen's Apply button to [OrgMutations.setPlanningAndActiveTimestamps], so a
 * host can't save one kind and silently drop the others (RR-337). There are no
 * default values for the same reason: leaving a kind out has to be spelled out.
 */
data class PlanningDates(
    val scheduled: OrgTimestamp?,
    val deadline: OrgTimestamp?,
    val active: List<OrgTimestamp>,
) {
    val isEmpty: Boolean get() = scheduled == null && deadline == null && active.isEmpty()

    /** The tab the Dates screen opens on when the caller asked for none: the first kind that is set. */
    val firstKind: PlanningKind
        get() = when {
            scheduled != null -> PlanningKind.SCHEDULED
            deadline != null -> PlanningKind.DEADLINE
            active.isNotEmpty() -> PlanningKind.ACTIVE
            else -> PlanningKind.SCHEDULED
        }

    companion object {
        val None = PlanningDates(scheduled = null, deadline = null, active = emptyList())
    }
}

/** What the Dates screen shows for this heading, and what confirming it unchanged writes back. */
val OrgHeadline.planningDates: PlanningDates
    get() = PlanningDates(planning.scheduled, planning.deadline, dedicatedActiveTimestamps)
