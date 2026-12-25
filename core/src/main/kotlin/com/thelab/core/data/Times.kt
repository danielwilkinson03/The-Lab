package com.thelab.core.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** A day, saved like 2031-04-05. */
typealias Day = @Serializable(DaySerializer::class) LocalDate

/** A moment in local time with its offset, saved to the second like 2031-04-05T06:45:00+02:00. */
typealias Moment = @Serializable(MomentSerializer::class) OffsetDateTime

/** A time of day, whatever the time zone, saved to the minute like 20:30. */
typealias ClockTime = @Serializable(ClockTimeSerializer::class) LocalTime

object DaySerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("Day", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

object MomentSerializer : KSerializer<OffsetDateTime> {
    // Lower case xxx writes +00:00 where the usual format writes Z, which the relay refuses.
    private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx")
    override val descriptor = PrimitiveSerialDescriptor("Moment", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: OffsetDateTime) = encoder.encodeString(format.format(value))
    override fun deserialize(decoder: Decoder): OffsetDateTime = OffsetDateTime.parse(decoder.decodeString())
}

object ClockTimeSerializer : KSerializer<LocalTime> {
    private val format = DateTimeFormatter.ofPattern("HH:mm")
    override val descriptor = PrimitiveSerialDescriptor("ClockTime", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalTime) = encoder.encodeString(format.format(value))
    override fun deserialize(decoder: Decoder): LocalTime = LocalTime.parse(decoder.decodeString())
}

/** Every day from this one through [last]. */
fun LocalDate.daysThrough(last: LocalDate): List<LocalDate> =
    generateSequence(this) { it.plusDays(1) }.takeWhile { it <= last }.toList()
