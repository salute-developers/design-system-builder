package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DraftChangeRevertDependents
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.designsystems.application.JournalRevertSelection
import com.dsbuilder.ds.designsystems.domain.ChangeOperation
import com.dsbuilder.ds.designsystems.domain.JournalAction
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Замыкание выбора журнала: зависимости модулей, затронутые пробой адреса, пути параметров и пределы. */
class JournalSelectionPlannerTest {
    private val owner = UUID.randomUUID()
    private val draft = UUID.randomUUID()

    @Test
    fun `independent actions form the composition without related rows`() = runBlocking {
        val a = standalone("token")
        val b = standalone("token")
        val subjects = FakeSubjects()
        val planned = plan(listOf(a, b), subjects, JournalRevertSelection.Ids(listOf(a.actionId, b.actionId)))

        assertEquals(listOf(a, b), planned.selected)
        assertEquals(emptyList(), planned.related)
        assertEquals(mapOf(a.address() to null, b.address() to null), planned.participants)
        assertNull(planned.blocked)
        assertEquals(1, subjects.probes.size)
    }

    @Test
    fun `module dependency pulls the whole later package`() = runBlocking {
        val creation = standalone("token")
        val laterValue = "token-value" to UUID.randomUUID()
        val otherMember = "token-value" to UUID.randomUUID()
        val group = grouped(laterValue)
        val subjects = FakeSubjects(groups = mapOf(group.groupId() to listOf(laterValue, otherMember)))
        val dependents = DraftChangeRevertDependents { _, _, entities ->
            if (creation.address() in entities) setOf(laterValue) else emptySet()
        }
        val planned = plan(listOf(group, creation), subjects, ids(creation), listOf(dependents))

        assertEquals(listOf(group), planned.related)
        assertEquals(setOf(creation.address(), laterValue, otherMember), planned.participants.keys)
        // Зависимости найдены до пробы: проба одна и уже видит весь состав.
        assertEquals(1, subjects.probes.size)
    }

    @Test
    fun `addresses touched by the probe add their actions and probe again`() = runBlocking {
        val chosen = standalone("palette")
        val derived = standalone("token-value")
        val subjects = FakeSubjects(touched = mutableListOf(listOf(derived.address()), emptyList()))
        val planned = plan(listOf(chosen, derived), subjects, ids(chosen))

        assertEquals(listOf(derived), planned.related)
        assertEquals(2, subjects.probes.size)
    }

    @Test
    fun `hidden addresses join the composition without a related row`() = runBlocking {
        val creation = standalone("token")
        val hidden = "token-value" to UUID.randomUUID()
        val dependents = DraftChangeRevertDependents { _, _, entities ->
            if (creation.address() in entities) setOf(hidden) else emptySet()
        }
        val planned = plan(listOf(creation), FakeSubjects(), ids(creation), listOf(dependents))

        assertEquals(emptyList(), planned.related)
        assertEquals(setOf(creation.address(), hidden), planned.participants.keys)
    }

    @Test
    fun `hidden addresses touched by the probe stay with the guard instead of the composition`() = runBlocking {
        val chosen = standalone("palette")
        val derived = "token-value" to UUID.randomUUID()
        val subjects = FakeSubjects(touched = mutableListOf(listOf(derived)), hidden = setOf(derived))
        val planned = plan(listOf(chosen), subjects, ids(chosen))

        assertEquals(mapOf(chosen.address() to null), planned.participants)
        assertEquals(1, subjects.probes.size)
    }

    @Test
    fun `invalid paths of a partial participant are reported by their own code`() {
        assertEquals("INVALID_REVERT_PATHS", failureCode(DsFailure.InvalidRequest("invalid_revert_paths")))
    }

    @Test
    fun `one parameter keeps its paths and both parameters revert the whole value`() = runBlocking {
        val value = UUID.randomUUID()
        val light = parameter(value, "light")
        val dark = parameter(value, "dark")
        val actions = listOf(light, dark)

        val one = plan(actions, FakeSubjects(), ids(light))
        assertEquals(mapOf(("token-value" to value) to setOf("light")), one.participants)

        val both = plan(actions, FakeSubjects(), JournalRevertSelection.Ids(listOf(light.actionId, dark.actionId)))
        assertEquals(mapOf(("token-value" to value) to null), both.participants)
    }

    @Test
    fun `a touched parameter address reverts every parameter of that value`() = runBlocking {
        val value = UUID.randomUUID()
        val light = parameter(value, "light")
        val dark = parameter(value, "dark")
        val palette = standalone("palette")
        val subjects = FakeSubjects(touched = mutableListOf(listOf("token-value" to value), emptyList()))
        val planned = plan(listOf(palette, light, dark), subjects, ids(palette))

        assertEquals(listOf(light, dark), planned.related)
        assertEquals(null, planned.participants["token-value" to value])
    }

    @Test
    fun `select all by source skips excluded and unknown exclusions`() = runBlocking {
        val color = standalone("token", sources = setOf("colors"))
        val excluded = standalone("token", sources = setOf("colors"))
        val size = standalone("token", sources = setOf("sizes"))
        val planned = plan(
            listOf(color, excluded, size),
            FakeSubjects(),
            JournalRevertSelection.Filter("colors", listOf(excluded.actionId, "s_token_gone_")),
        )
        assertEquals(listOf(color), planned.selected)

        val all = plan(listOf(color, excluded, size), FakeSubjects(), JournalRevertSelection.Filter(null, emptyList()))
        assertEquals(3, all.selected.size)
    }

    @Test
    fun `probe failures block the plan while a vanished subject means a stale list`() = runBlocking {
        val a = standalone("token")
        val conflict = DsFailure.Conflict("REVERT_DEPENDENCY_CONFLICT")
        val blocked = plan(listOf(a), FakeSubjects(failure = conflict), ids(a))
        assertEquals(conflict, blocked.blocked)
        assertEquals("REVERT_DEPENDENCY_CONFLICT", failureCode(conflict))

        val stale = JournalSelectionPlanner(
            listOf(a),
            FakeSubjects(failure = DsFailure.NotFound).port(),
            emptyList(),
            owner,
            draft,
        )
            .plan(ids(a))
        assertEquals("DRAFT_CHANGED", assertIs<DsFailure.Conflict>(failed(stale)).code)
    }

    @Test
    fun `unknown ids are stale and an empty selection is invalid`() = runBlocking {
        val a = standalone("token")
        val unknown = JournalSelectionPlanner(listOf(a), FakeSubjects().port(), emptyList(), owner, draft)
            .plan(JournalRevertSelection.Ids(listOf("s_token_gone_")))
        assertEquals("DRAFT_CHANGED", assertIs<DsFailure.Conflict>(failed(unknown)).code)

        val empty = JournalSelectionPlanner(listOf(a), FakeSubjects().port(), emptyList(), owner, draft)
            .plan(JournalRevertSelection.Filter("sizes", emptyList()))
        assertEquals("invalid_revert_selection", assertIs<DsFailure.InvalidRequest>(failed(empty)).code)
    }

    @Test
    fun `independent dependencies of many selected actions are found in one step`() = runBlocking {
        val creations = List(11) { standalone("token") }
        val deps = creations.associate { it.address() to ("component-token" to UUID.randomUUID()) }
        val dependents = DraftChangeRevertDependents { _, _, entities -> entities.mapNotNull(deps::get).toSet() }
        val subjects = FakeSubjects()
        val planned = plan(
            creations,
            subjects,
            JournalRevertSelection.Ids(creations.map { it.actionId }),
            listOf(dependents),
        )

        assertEquals(22, planned.participants.size)
        assertEquals(1, subjects.probes.size)
    }

    @Test
    fun `a chain deeper than ten steps is too large`() = runBlocking {
        val start = standalone("token")
        val dependents = DraftChangeRevertDependents { _, _, entities ->
            entities.map { "token" to UUID.randomUUID() }.toSet()
        }
        val result = JournalSelectionPlanner(listOf(start), FakeSubjects().port(), listOf(dependents), owner, draft)
            .plan(ids(start))
        assertEquals("REVERT_SELECTION_TOO_LARGE", assertIs<DsFailure.Unprocessable>(failed(result)).code)
    }

    @Test
    fun `packages are read in one batch and an oversized selection is refused before reading them`() = runBlocking {
        val members = List(3) { "token-value" to UUID.randomUUID() }
        val packages = members.map(::grouped)
        val groups = packages.zip(members).associate { (group, member) -> group.groupId() to listOf(member) }
        val subjects = FakeSubjects(groups = groups)
        val planned = plan(packages, subjects, JournalRevertSelection.Filter(null, emptyList()))
        assertEquals(members.toSet(), planned.participants.keys)
        assertEquals(1, subjects.memberReads.size)

        val many = List(2_001) { grouped("token-value" to UUID.randomUUID()) }
        val refused = FakeSubjects()
        val result = JournalSelectionPlanner(many, refused.port(), emptyList(), owner, draft)
            .plan(JournalRevertSelection.Filter(null, emptyList()))
        assertEquals("REVERT_SELECTION_TOO_LARGE", assertIs<DsFailure.Unprocessable>(failed(result)).code)
        assertEquals(emptyList(), refused.memberReads)
    }

    @Test
    fun `fingerprint follows the composition and the blocked reason`() = runBlocking {
        val a = standalone("token")
        val b = standalone("token")
        val one = plan(listOf(a, b), FakeSubjects(), ids(a))
        val two = plan(listOf(a, b), FakeSubjects(), JournalRevertSelection.Ids(listOf(a.actionId, b.actionId)))
        val blocked = plan(listOf(a, b), FakeSubjects(failure = DsFailure.Conflict("X")), ids(a))

        assertEquals(one.fingerprint(3), plan(listOf(a, b), FakeSubjects(), ids(a)).fingerprint(3))
        assertNotEquals(one.fingerprint(3), two.fingerprint(3))
        assertNotEquals(one.fingerprint(3), blocked.fingerprint(3))
        assertNotEquals(one.fingerprint(3), one.fingerprint(4))
    }

    private suspend fun plan(
        actions: List<JournalAction>,
        subjects: FakeSubjects,
        selection: JournalRevertSelection,
        dependents: List<DraftChangeRevertDependents> = emptyList(),
    ): JournalSelectionPlanResult.Planned = assertIs<JournalSelectionPlanResult.Planned>(
        JournalSelectionPlanner(actions, subjects.port(), dependents, owner, draft).plan(selection),
    )

    private fun failed(result: JournalSelectionPlanResult) =
        assertIs<JournalSelectionPlanResult.Failed>(result).failure

    private fun ids(action: JournalAction) = JournalRevertSelection.Ids(listOf(action.actionId))

    private fun standalone(type: String, sources: Set<String> = setOf("colors")): JournalAction {
        val id = UUID.randomUUID()
        return action("s_${type}_${id}_", false, type, id, sources)
    }

    private fun parameter(value: UUID, path: String) =
        action("s_token-value_${value}_$path", false, "token-value", value, setOf("colors"), setOf(path))

    private fun grouped(representative: Pair<String, UUID>) =
        action("g_${UUID.randomUUID()}", true, representative.first, representative.second, setOf("colors"))

    private fun action(
        id: String,
        grouped: Boolean,
        type: String,
        entity: UUID,
        sources: Set<String>,
        paths: Set<String>? = null,
    ) = JournalAction(
        id, grouped, type, entity, paths?.single(), sources, null, Instant.EPOCH, ChangeOperation.UPDATED,
        JsonObject(emptyMap()), revertPaths = paths,
    )

    private fun JournalAction.address() = entityType to entityId

    private fun JournalAction.groupId() = UUID.fromString(actionId.removePrefix("g_"))
}

/** Черновик в памяти: участники пакетов, все адреса видимы, проба возвращает заданные затронутые адреса. */
private class FakeSubjects(
    private val groups: Map<UUID, List<JournalAddress>> = emptyMap(),
    private val touched: MutableList<List<JournalAddress>> = mutableListOf(),
    private val failure: DsFailure? = null,
    private val hidden: Set<JournalAddress> = emptySet(),
) {
    val probes = mutableListOf<Map<JournalAddress, Set<String>?>>()
    val memberReads = mutableListOf<Collection<UUID>>()

    fun port() = JournalSelectionSubjects(
        groupMembers = { ids ->
            memberReads += ids
            ids.flatMap { groups[it].orEmpty() }
        },
        groups = { addresses ->
            groups.flatMap { (group, members) -> members.map { it to group } }.toMap().filterKeys { it in addresses }
        },
        visible = { it.toSet() - hidden },
        probe = { participants ->
            probes += participants
            failure?.let { JournalRevertProbe.Failed(it) }
                ?: JournalRevertProbe.Succeeded(touched.removeFirstOrNull().orEmpty())
        },
    )
}
