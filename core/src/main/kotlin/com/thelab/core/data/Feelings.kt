package com.thelab.core.data

import kotlinx.serialization.Serializable
import java.time.LocalDate

/*
 * How the owner felt before training, from three taps, and what that says about the workout. It only ever suggests:
 * nothing here changes a workout. docs/WORKOUTS.md has the rules in words.
 */

/** One per day. Save it with [setFeeling]. */
val FEELING = DayKind("feeling", Feeling.serializer(), Feeling::check)

/** From 1, rough, to 5, great. `null` is not answered, because every answer is saved right away. */
@Serializable
data class Feeling(
    val day: Day,
    val sleep: Int? = null,
    /** 1 is very sore, 5 is not sore at all. */
    val muscles: Int? = null,
    val energy: Int? = null,
) {
    enum class Question { SLEEP, MUSCLES, ENERGY }

    operator fun get(question: Question): Int? = when (question) {
        Question.SLEEP -> sleep
        Question.MUSCLES -> muscles
        Question.ENERGY -> energy
    }

    fun with(question: Question, answer: Int?): Feeling = when (question) {
        Question.SLEEP -> copy(sleep = answer)
        Question.MUSCLES -> copy(muscles = answer)
        Question.ENERGY -> copy(energy = answer)
    }

    internal val answers get() = Question.entries.mapNotNull(::get)

    internal fun check() {
        checkDay(day)
        require(answers.isNotEmpty()) { "a feeling needs an answer" }
        require(answers.all { it in ANSWERS }) { "an answer is out of range" }
    }

    companion object {
        val ANSWERS = 1..5
    }
}

/** What to do with a day like this. */
enum class Readiness { PUSH, AS_PLANNED, EASIER }

/** `null` until everything is answered. */
val Feeling.readiness: Readiness? get() {
    if (answers.size < Feeling.Question.entries.size) return null
    return when (answers.sum()) {
        in 12..15 -> Readiness.PUSH
        in 8..11 -> Readiness.AS_PLANNED
        else -> Readiness.EASIER
    }
}

fun Reader.feeling(day: LocalDate): Feeling? = get(FEELING, day)?.data

/** Answers one question. `null` takes the answer back, and a day without any has no record. */
fun Editor.setFeeling(day: LocalDate, question: Feeling.Question, answer: Int?) {
    val new = (feeling(day) ?: Feeling(day)).with(question, answer)
    if (new.answers.isEmpty()) clear(FEELING, day) else set(FEELING, new)
}
