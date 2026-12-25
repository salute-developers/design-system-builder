package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DraftChangeRevertDependents
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.designsystems.application.JournalRevertSelection
import com.dsbuilder.ds.designsystems.domain.JournalAction
import java.util.UUID

/** Предметный адрес участника отмены: тип и идентификатор сущности. */
internal typealias JournalAddress = Pair<String, UUID>

/** Доступ планировщика к черновику: состав пакетов, видимость адресов и пробная отмена. */
internal class JournalSelectionSubjects(
    /** Все предметные адреса пакетов в этом черновике. */
    val groupMembers: (Collection<UUID>) -> List<JournalAddress>,
    /** Пакет, которому сейчас принадлежит каждый адрес; адреса вне пакетов в ответ не попадают. */
    val groups: (Collection<JournalAddress>) -> Map<JournalAddress, UUID>,
    /** Видимые в журнале адреса, в которые политики видимости сворачивают переданные адреса. */
    val visible: (Collection<JournalAddress>) -> Set<JournalAddress>,
    /** Отменяет участников (`null` — целиком, иначе по путям) и всегда откатывает результат. */
    val probe: suspend (Map<JournalAddress, Set<String>?>) -> JournalRevertProbe,
)

/** Итог пробной отмены, после которого данные возвращены к состоянию до пробы. */
internal sealed interface JournalRevertProbe {
    /** Отмена прошла; [touched] — адреса технических состояний, которые она изменила. */
    data class Succeeded(val touched: List<JournalAddress>) : JournalRevertProbe

    /** Отмена или проверка перед фиксацией отказала. */
    data class Failed(val failure: DsFailure) : JournalRevertProbe
}

/** Результат расчёта состава отмены выбора. */
internal sealed interface JournalSelectionPlanResult {
    /** Состав рассчитан; [blocked] — неустранимый отказ пробы. */
    data class Planned(
        val selected: List<JournalAction>,
        val related: List<JournalAction>,
        val participants: Map<JournalAddress, Set<String>?>,
        val blocked: DsFailure?,
    ) : JournalSelectionPlanResult {
        /** Отпечаток состава и признака неотменяемости для сверки команды с показанным расчётом. */
        fun fingerprint(revision: Long): String = RequestHash.canonical(
            listOf(
                revision,
                (selected + related).map { listOf(it.actionId, it.changedAt.toString()) }.sortedBy { it.first() },
                blocked?.let(::failureCode),
            ),
        )
    }

    /** Запрос отклонён до расчёта или состав превысил пределы. */
    data class Failed(val failure: DsFailure) : JournalSelectionPlanResult
}

/**
 * Замыкание выбора действий журнала. Сначала спрашивает предметные модули о зависимостях всех новых участников
 * шага, затем пробует отменить весь состав; адреса, затронутые пробой вне состава, тоже входят в состав.
 * Повторяет, пока состав растёт. Пакет входит в состав целиком, самостоятельное действие параметра — своими путями.
 */
internal class JournalSelectionPlanner(
    private val actions: List<JournalAction>,
    private val subjects: JournalSelectionSubjects,
    private val dependents: List<DraftChangeRevertDependents>,
    private val designSystemId: UUID,
    private val draftId: UUID,
) {
    private val byId = actions.associateBy { it.actionId }
    private val standalone: Map<JournalAddress, List<JournalAction>> = actions.filterNot { it.grouped }
        .flatMap { action ->
            listOfNotNull(
                action.entityType to action.entityId,
                action.relatedSubject?.let { it.entityType to it.entityId },
            ).map { it to action }
        }
        .groupBy({ it.first }, { it.second })
    private val chosen = linkedSetOf<String>()
    private val participants = linkedMapOf<JournalAddress, Set<String>?>()

    @Suppress("ReturnCount") // Каждый отказ выбора и пределов возвращается до следующей пробы.
    suspend fun plan(selection: JournalRevertSelection): JournalSelectionPlanResult {
        val selected = select(selection) ?: return JournalSelectionPlanResult.Failed(DRAFT_CHANGED)
        if (selected.isEmpty()) {
            return JournalSelectionPlanResult.Failed(DsFailure.InvalidRequest("invalid_revert_selection"))
        }
        // Предел проверяется до раскрытия пакетов: чтение их состава идёт под блокировкой дизайн-системы.
        if (selected.size > MAX_ACTIONS) return TOO_LARGE
        var pending: Set<JournalAddress> = grow { add(selected) }
        repeat(MAX_ROUNDS + 1) {
            if (chosen.size > MAX_ACTIONS || participants.size > MAX_PARTICIPANTS) return TOO_LARGE
            val asked = pending
            pending = grow { includeAll(dependents.flatMap { it.required(designSystemId, draftId, asked) }, true) }
            if (pending.isEmpty()) {
                val probe = subjects.probe(participants.toMap())
                if (probe is JournalRevertProbe.Failed) return blocked(selected, probe.failure)
                pending = grow { includeAll((probe as JournalRevertProbe.Succeeded).touched, false) }
                if (pending.isEmpty()) return planned(selected, null)
            }
        }
        return TOO_LARGE
    }

    /** Отказ пробы делает состав неотменяемым; исчезнувший участник означает устаревший список. */
    private fun blocked(selected: List<JournalAction>, failure: DsFailure): JournalSelectionPlanResult =
        if (failure == DsFailure.NotFound) {
            JournalSelectionPlanResult.Failed(
                DRAFT_CHANGED,
            )
        } else {
            planned(selected, failure)
        }

    private fun select(selection: JournalRevertSelection): List<JournalAction>? = when (selection) {
        is JournalRevertSelection.Ids -> selection.actionIds.map { byId[it] ?: return null }
        is JournalRevertSelection.Filter -> {
            val excluded = selection.excludedActionIds.toSet()
            actions.filter { (selection.source == null || selection.source in it.sources) && it.actionId !in excluded }
        }
    }

    private fun planned(selected: List<JournalAction>, blocked: DsFailure?): JournalSelectionPlanResult.Planned {
        val selectedIds = selected.mapTo(hashSetOf()) { it.actionId }
        val (own, related) = actions.filter { it.actionId in chosen }.partition { it.actionId in selectedIds }
        return JournalSelectionPlanResult.Planned(own, related, participants.toMap(), blocked)
    }

    /** Выполняет [block] и возвращает участников, добавленных или расширенных им. */
    private inline fun grow(block: () -> Unit): Set<JournalAddress> {
        val before = participants.toMap()
        block()
        normalizePaths()
        return participants.filter { (address, paths) -> address !in before || before[address] != paths }.keys
    }

    /**
     * Добавляет действия снимка в состав: пакеты целиком одним чтением их участников, самостоятельные действия —
     * своими путями.
     */
    private fun add(actions: Collection<JournalAction>) {
        val (groups, singles) = actions.filter { chosen.add(it.actionId) }.partition { it.grouped }
        if (groups.isNotEmpty()) {
            subjects.groupMembers(groups.map { UUID.fromString(it.actionId.removePrefix("g_")) }).forEach(::full)
        }
        singles.forEach { action ->
            addPaths(action.entityType to action.entityId, action.revertPaths?.takeIf { it.isNotEmpty() })
            action.relatedSubject?.let { full(it.entityType to it.entityId) }
        }
    }

    /** Пути добавляются к частичному участнику; `null` или уже полный участник отменяются целиком. */
    private fun addPaths(address: JournalAddress, paths: Set<String>?) {
        participants[address] = paths?.takeUnless { address in participants && participants[address] == null }
            ?.plus(participants[address].orEmpty())
    }

    /**
     * Добавляет адреса шага одним чтением видимости и пакетов: через их видимые действия, а адреса без действия —
     * скрытыми участниками, если [keepHidden]. Скрытые адреса, затронутые пробой, в состав не входят:
     * `JournalRevertGuard` оставляет такие производные обновления команде отмены.
     */
    private fun includeAll(addresses: Collection<JournalAddress>, keepHidden: Boolean) {
        val candidates = addresses.filterNot { it in participants && participants[it] == null }.distinct()
        if (candidates.isEmpty()) return
        val visible = subjects.visible(candidates)
        add(subjects.groups(candidates + visible).values.mapNotNull { byId["g_$it"] })
        // Затронутый адрес отменяется целиком, поэтому его параметрические действия входят в состав все.
        val touched = visible.flatMap { standalone[it].orEmpty() }
        add(touched)
        touched.forEach { full(it.entityType to it.entityId) }
        // Адрес, не вошедший в состав ни через одно действие, отменяется скрытым участником.
        if (keepHidden) candidates.filterNot { it in participants }.forEach(::full)
    }

    private fun full(address: JournalAddress) {
        participants[address] = null
    }

    /** Если в состав вошли все действия параметров адреса, адрес отменяется целиком. */
    private fun normalizePaths() {
        participants.replaceAll { address, paths ->
            paths.takeUnless { standalone[address].orEmpty().all { it.actionId in chosen } }
        }
    }

    private companion object {
        val DRAFT_CHANGED = DsFailure.Conflict("DRAFT_CHANGED")
        const val MAX_ROUNDS = 10
        const val MAX_ACTIONS = 2_000
        const val MAX_PARTICIPANTS = 20_000
        val TOO_LARGE = JournalSelectionPlanResult.Failed(
            DsFailure.Unprocessable(
                "REVERT_SELECTION_TOO_LARGE",
                "The selection exceeds $MAX_ACTIONS actions, $MAX_PARTICIPANTS subjects " +
                    "or $MAX_ROUNDS dependency steps",
            ),
        )
    }
}

/** Стабильный код отказа для `blockedReason`. */
internal fun failureCode(failure: DsFailure): String = when (failure) {
    is DsFailure.Conflict -> failure.code
    is DsFailure.Unprocessable -> failure.code
    // Частичный участник, пути которого не восстановить: `invalid_revert_paths`.
    is DsFailure.InvalidRequest -> failure.code.uppercase()
    else -> "REVERT_DEPENDENCY_CONFLICT"
}
