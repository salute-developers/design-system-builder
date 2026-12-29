package com.dsbuilder.ds.themes.domain.palette

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Чтение и запись палитры темы в форме архива. */
object ArchivedPaletteCodec {
    private val hex = Regex("^#[0-9A-Fa-f]{6}$")
    private const val MAX_LABEL = 64

    /**
     * Разбирает [element] и проверяет форму, уникальность групп и подписей, ступени, источники растяжек и привязки к
     * определениям [tokenNames] (имена в нижнем регистре). Возвращает палитру или текст отказа.
     */
    fun parse(element: JsonObject, tokenNames: Set<String>): Result<ArchivedTenantPalette> = runCatching {
        element.keys.firstOrNull { it !in setOf("template", "groups", "tokenGroups") }
            ?.let { error("palette: неизвестное поле $it") }
        val rows = (element["template"] as? JsonArray ?: error("palette.template: нужен массив растяжек"))
            .map { raw ->
                val ramp = raw as? JsonObject ?: error("palette.template: растяжка должна быть объектом")
                val ref = rampRef("palette.template", ramp["type"], ramp["shade"])
                ref to steps("palette.template.${ref.key}", ramp["steps"])
            }
        rows.groupBy { it.first }.keys.takeIf { it.size != rows.size }
            ?.let { error("palette.template: растяжка повторяется") }
        val template = rows.toMap()
        require(template.isNotEmpty()) { "palette.template: шаблон пуст" }
        val groups = (element["groups"] as? JsonArray ?: error("palette.groups: нужен массив групп")).map { raw ->
            group(raw as? JsonObject ?: error("palette.groups: группа должна быть объектом"), template)
        }
        groups.groupBy { it.label.lowercase() }.values.firstOrNull { it.size > 1 }
            ?.let { error("palette.groups: повторяется подпись группы ${it.first().label}") }
        groups.mapNotNull { it.systemKey }.groupBy { it }.values.firstOrNull { it.size > 1 }
            ?.let { error("palette.groups: повторяется системная группа ${it.first().wireValue}") }
        val labels = groups.associateBy { it.label.lowercase() }
        val assignments = when (val value = element["tokenGroups"]) {
            null, JsonNull -> emptyMap()
            is JsonObject -> value.entries.associate { (token, label) ->
                val group = (label as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: error("palette.tokenGroups.$token: нужна подпись группы")
                require(token.lowercase() in tokenNames) {
                    "palette.tokenGroups: токен $token не объявлен в meta.json"
                }
                require(group.lowercase() in labels) { "palette.tokenGroups.$token: неизвестная группа $group" }
                token.lowercase() to labels.getValue(group.lowercase()).label
            }
            else -> error("palette.tokenGroups: нужен объект")
        }
        ArchivedTenantPalette(template, groups, assignments)
    }

    /** Палитра темы [state] в форме архива; [tokenNames] — идентификатор определения → имя без режима. */
    fun encode(state: TenantPaletteState, tokenNames: Map<String, String>): JsonObject {
        val labels = state.groups.associate { it.id to it.label }
        return buildJsonObject {
            put(
                "template",
                buildJsonArray {
                    state.template.entries.sortedBy { it.key.key }.forEach { (ramp, steps) ->
                        add(
                            buildJsonObject {
                                put("type", ramp.type.wireValue)
                                put("shade", ramp.shade)
                                put("steps", stepsJson(steps))
                            },
                        )
                    }
                },
            )
            put(
                "groups",
                buildJsonArray {
                    state.groups.forEach { group ->
                        add(
                            buildJsonObject {
                                put("kind", group.kind.wireValue)
                                put("systemKey", group.systemKey?.wireValue)
                                put("label", group.label)
                                put(
                                    "ramps",
                                    buildJsonArray {
                                        state.ramps.filter { it.groupId == group.id }.forEach { add(rampJson(it)) }
                                    },
                                )
                            },
                        )
                    }
                },
            )
            put(
                "tokenGroups",
                buildJsonObject {
                    state.tokenGroups.entries
                        .mapNotNull { (token, group) -> tokenNames[token]?.let { it to labels[group] } }
                        .sortedBy { it.first }
                        .forEach { (token, label) -> put(token, label) }
                },
            )
        }
    }

    private fun group(value: JsonObject, template: Map<PaletteRampRef, Map<Int, String>>): ArchivedPaletteGroup {
        val kind = PaletteGroupKind.fromWire(text(value["kind"])) ?: error("palette.groups: неизвестный вид группы")
        val systemKey = text(value["systemKey"])?.let {
            SystemPaletteGroup.fromWire(it) ?: error("palette.groups: неизвестная системная группа $it")
        }
        require((kind == PaletteGroupKind.SYSTEM) == (systemKey != null)) {
            "palette.groups: ключ systemKey есть только у системной группы"
        }
        val label = text(value["label"])?.trim()?.takeIf(String::isNotEmpty)
            ?: error("palette.groups: у группы нет подписи")
        require(label.length <= MAX_LABEL) { "palette.groups: подпись $label длиннее $MAX_LABEL символов" }
        val ramps = (value["ramps"] as? JsonArray ?: error("palette.groups.$label: нужен массив растяжек")).map { raw ->
            ramp(label, raw as? JsonObject ?: error("palette.groups.$label: растяжка должна быть объектом"), template)
        }
        require(ramps.map { it.slot }.toSet().size == ramps.size) { "palette.groups.$label: слот повторяется" }
        return ArchivedPaletteGroup(kind, systemKey, label, ramps)
    }

    private fun ramp(
        label: String,
        value: JsonObject,
        template: Map<PaletteRampRef, Map<Int, String>>,
    ): ArchivedPaletteRamp {
        val path = "palette.groups.$label"
        val slot = PaletteRampRef.parse(text(value["slot"]).orEmpty()) ?: error("$path: некорректный slot")
        val source = PaletteRampRef.parse(text(value["source"]).orEmpty()) ?: error("$path: некорректный source")
        require(source in template) { "$path: источник ${source.key} не входит в template" }
        val origin = PaletteRampOrigin.fromWire(text(value["origin"])) ?: error("$path: некорректный origin")
        val anchor = when (val raw = value["anchor"]) {
            null, JsonNull -> null
            is JsonObject -> {
                val step = (raw["step"] as? JsonPrimitive)?.intOrNull ?: error("$path: anchor.step — число")
                val color = text(raw["value"])?.takeIf(hex::matches) ?: error("$path: anchor.value — #RRGGBB")
                PaletteAnchor(step, color)
            }
            else -> error("$path: anchor — объект")
        }
        val added = (value["added"] as? JsonPrimitive)?.booleanOrNull ?: error("$path: added — логическое значение")
        return ArchivedPaletteRamp(slot, source, added, origin, anchor, steps("$path.${slot.key}", value["steps"]))
    }

    private fun rampRef(path: String, type: JsonElement?, shade: JsonElement?): PaletteRampRef {
        val ref = PaletteRampRef.parse("${text(type)}.${text(shade)}")
        return requireNotNull(ref?.takeIf { text(type) != null && text(shade) != null }) {
            "$path: некорректная растяжка"
        }
    }

    private fun steps(path: String, element: JsonElement?): Map<Int, String> {
        val value = element as? JsonObject ?: error("$path: steps — объект ступеней")
        return value.entries.associate { (step, color) ->
            val number = step.toIntOrNull() ?: error("$path: ступень $step — не число")
            val text = text(color)?.takeIf(hex::matches) ?: error("$path.$step: цвет ступени — #RRGGBB")
            number to text
        }
    }

    private fun rampJson(ramp: StoredPaletteRamp) = buildJsonObject {
        put("slot", ramp.slot.key)
        put("source", ramp.source.key)
        put("added", ramp.added)
        put("origin", ramp.origin.wireValue)
        put(
            "anchor",
            ramp.anchor?.let {
                buildJsonObject {
                    put("step", it.step)
                    put("value", it.value)
                }
            } ?: JsonNull,
        )
        put("steps", stepsJson(ramp.steps))
    }

    private fun stepsJson(steps: Map<Int, String>) = buildJsonObject {
        steps.entries.sortedBy { it.key }.forEach { (step, color) -> put(step.toString(), color) }
    }

    private fun text(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
}
