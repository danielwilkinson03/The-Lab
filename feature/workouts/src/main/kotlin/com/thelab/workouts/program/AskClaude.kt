package com.thelab.workouts.program

import com.thelab.core.data.Program
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.asName
import com.thelab.core.ui.buildWithClaudeText

/** Asks Claude for a new program. [now] is the one the owner follows. The owner's notes stay out. */
internal fun askForProgram(now: Program?, unit: WeightUnit): String = buildWithClaudeText(
    "Build a training program with me. First ask me what you need to know, such as my goal, which days and how long I can train, and what I like or can't do.",
    if (now == null) "I don't follow a program now." else "This is the program I follow now, ${now.name.asName(100)}:",
    *now?.routines.orEmpty().flatMap { routine ->
        val days = if (now?.order == Program.Order.WEEKDAYS) " (${routine.whenText()})" else ""
        listOf("", routine.name.asName(100) + days) + routine.exercises.map { "- ${it.exercise.name.asName(100)}: ${it.setsText(unit).replace("\n", ", ")}" }
    }.toTypedArray(),
)
