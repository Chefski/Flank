package com.chefski.flank.data.api

import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sign
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** An ISO-8601 timestamp with its offset, with or without fractional seconds. */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("flank.Instant", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Instant {
        val text = decoder.decodeString()
        return try {
            OffsetDateTime.parse(text).toInstant()
        } catch (error: DateTimeException) {
            throw SerializationException("Expected an ISO-8601/RFC3339 timestamp, got \"$text\".", error)
        }
    }

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
}

/** Seconds since 1970, which is how the favourites are stored on every platform. */
object EpochSecondsSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("flank.EpochSeconds", PrimitiveKind.DOUBLE)

    override fun deserialize(decoder: Decoder): Instant =
        Instant.ofEpochMilli((decoder.decodeDouble() * 1000).roundToLong())

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeDouble(value.toEpochMilli() / 1000.0)
}

/** An enum the API sends as text. */
interface RawValued {
    val rawValue: String
}

/**
 * Reads a value it doesn't recognise as [unknown] instead of failing the whole payload when
 * the API adds a new one.
 */
abstract class UnknownCaseSerializer<E>(
    private val values: List<E>,
    private val unknown: E,
) : KSerializer<E> where E : Enum<E>, E : RawValued {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("flank." + unknown.javaClass.simpleName, PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): E {
        val text = decoder.element()?.let { (it as? JsonPrimitive)?.content } ?: return unknown
        return values.firstOrNull { it.rawValue == text } ?: unknown
    }

    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(value.rawValue)
}

/** Reads an array, dropping the elements that fail instead of failing the whole array. */
open class LossyListSerializer<T>(private val element: KSerializer<T>) : KSerializer<List<T>> {
    private val list = ListSerializer(element)

    override val descriptor: SerialDescriptor = SerialDescriptor("flank.LossyList", list.descriptor)

    override fun deserialize(decoder: Decoder): List<T> {
        val array = decoder.element() as? JsonArray ?: return emptyList()
        return array.mapNotNull { decoder.readOrNull(element, it) }
    }

    override fun serialize(encoder: Encoder, value: List<T>) = encoder.encodeSerializableValue(list, value)
}

/** Reads a value that must never cost what it is part of: anything unreadable is null. */
open class TolerantSerializer<T : Any>(private val value: KSerializer<T>) : KSerializer<T?> {
    override val descriptor: SerialDescriptor = SerialDescriptor("flank.Tolerant", value.descriptor).nullable

    override fun deserialize(decoder: Decoder): T? {
        val element = decoder.element()
        return if (element == null || element is JsonNull) null else decoder.readOrNull(value, element)
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: T?) {
        if (value == null) encoder.encodeNull() else encoder.encodeSerializableValue(this.value, value)
    }
}

/** Like [TolerantSerializer], for a value that has a natural "nothing here" form. */
open class FallbackSerializer<T : Any>(
    private val value: KSerializer<T>,
    private val fallback: T,
) : KSerializer<T> {
    override val descriptor: SerialDescriptor = SerialDescriptor("flank.Fallback", value.descriptor)

    override fun deserialize(decoder: Decoder): T =
        decoder.element()?.let { decoder.readOrNull(value, it) } ?: fallback

    override fun serialize(encoder: Encoder, value: T) = encoder.encodeSerializableValue(this.value, value)
}

object TolerantBooleanSerializer : TolerantSerializer<Boolean>(Boolean.serializer())

/** Like [LenientStringSerializer], with empty text for anything unreadable. */
object TextOrEmptySerializer : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("flank.TextOrEmpty", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String = LenientStringSerializer.deserialize(decoder).orEmpty()

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** Like [LenientIntSerializer], for a number its owner can't do without. */
object RequiredIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("flank.RequiredInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int =
        LenientIntSerializer.deserialize(decoder) ?: throw SerializationException("Expected a whole number.")

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

/** Text, or a whole number as text. Anything else is null. */
object LenientStringSerializer : LenientSerializer<String>(PrimitiveKind.STRING) {
    override fun read(primitive: JsonPrimitive): String? =
        if (primitive.isString) primitive.content else primitive.content.toLongOrNull()?.toString()

    override fun write(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** A whole number, also from "7" or 7.0. Anything else is null, numbers out of range too. */
object LenientIntSerializer : LenientSerializer<Int>(PrimitiveKind.INT) {
    override fun read(primitive: JsonPrimitive): Int? {
        primitive.content.toIntOrNull()?.let { return it }
        if (primitive.isString) return null
        val number = primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val rounded = sign(number) * floor(abs(number) + 0.5)
        return if (rounded in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) rounded.toInt() else null
    }

    override fun write(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

/** A number, also from "7.5". Anything else is null. */
object LenientDoubleSerializer : LenientSerializer<Double>(PrimitiveKind.DOUBLE) {
    override fun read(primitive: JsonPrimitive): Double? = primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }

    override fun write(encoder: Encoder, value: Double) = encoder.encodeDouble(value)
}

abstract class LenientSerializer<T : Any>(kind: PrimitiveKind) : KSerializer<T?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("flank.Lenient$kind", kind).nullable

    protected abstract fun read(primitive: JsonPrimitive): T?
    protected abstract fun write(encoder: Encoder, value: T)

    override fun deserialize(decoder: Decoder): T? {
        val primitive = decoder.element() as? JsonPrimitive ?: return null
        return if (primitive is JsonNull) null else read(primitive)
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: T?) {
        if (value == null) encoder.encodeNull() else write(encoder, value)
    }
}

/** Null when this isn't JSON, which nothing here is read from. */
private fun Decoder.element(): JsonElement? = (this as? JsonDecoder)?.decodeJsonElement()

private fun <T> Decoder.readOrNull(serializer: KSerializer<T>, element: JsonElement): T? = try {
    (this as JsonDecoder).json.decodeFromJsonElement(serializer, element)
} catch (_: IllegalArgumentException) {
    // Also what a SerializationException is.
    null
}
