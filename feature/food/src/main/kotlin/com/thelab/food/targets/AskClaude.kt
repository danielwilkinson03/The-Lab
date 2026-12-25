package com.thelab.food.targets

import com.thelab.core.data.TargetCheck
import com.thelab.core.data.differByDay
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate

/** The Targets page for Claude, or `null` before a phase or targets are set. */
internal fun askAbout(page: TargetsPage, today: LocalDate): String? {
    val (preferences, goal, targets) = page
    if (goal == null && targets == null) return null
    val unit = preferences.weightUnit
    val lines = mutableListOf("My calorie targets, as of ${today.inFull()}. The app wrote this, so \"you\" is me.")
    if (goal != null) {
        lines += "Phase: ${goal.phase.label}, ${goal.paceText(unit)}, since ${goal.effectiveFrom.text(today)}"
        goal.goalWeightText(page.weightG, unit)?.let { lines += it }
    }
    if (page.weightG != null && page.weightDay != null) lines += "Weight trend: ${unit.text(page.weightG)}, from weigh-ins up to ${page.weightDay.inFull()}"
    if (targets != null) {
        lines += "${if (targets.differByDay) "Targets for an average day" else "Daily targets"} since ${targets.effectiveFrom.text(today)}: ${targets.everyDay.text()}"
        lines += targets.extras()
        for (day in page.weeks.flatMap { it.open }) shiftText(day.shiftCal)?.let { lines += "${day.day.inFull()}: ${kcal(day.energyCal!!)}. $it" }
    }
    when (val check = page.check) {
        is TargetCheck.Update -> lines += "This week's update suggests, but I haven't accepted: ${check.new.everyDay.text()}. ${check.reason()}"
        is TargetCheck.OnTrack -> lines += "This week's update: $ON_TRACK"
        is TargetCheck.TooLittleData -> lines += "This week's update: $TOO_LITTLE_DATA"
        TargetCheck.OnHold -> page.now?.let { lines += "Everything is on hold in the app now, so today's target is to hold my weight: ${it.nutrients.text()}. The rest applies again after that." }
        is TargetCheck.Later -> page.updated?.let { lines += "This week's update, applied by itself on ${it.data.day.text(today)}: ${it.data.title}. ${it.data.why}" }
        TargetCheck.NotSetUp, TargetCheck.Off -> Unit
    }
    val estimate = page.burned.estimate
    if (estimate == null) lines += "Calories burned: Not enough data yet" else {
        lines += "Calories burned: ${estimate.text()}"
        lines += estimate.explained(unit)
    }
    page.burned.weeks.filter { !it.isEnough }.forEach { lines += "Too little data: ${it.text(today)}" }
    for ((planned, itsTargets) in page.planned) {
        lines += "Planned from ${planned.effectiveFrom.text(today)}: ${planned.phase.label}, ${planned.paceText(unit)}" + itsTargets?.let { ", ${it.everyDay.text()}" }.orEmpty()
    }
    return askClaudeText(*lines.toTypedArray())
}
