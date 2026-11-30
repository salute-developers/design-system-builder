package com.dsbuilder.ds.themes.application.colortokens

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadTarget
import com.dsbuilder.ds.core.application.TokenComponentUsageReader
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.themes.application.tokengroups.TokenGroupRepository
import java.util.UUID

/** Возвращает имена компонентов, которые затронет удаление цветового токена, состояния или группы. */
class GetColorTokenUsagesUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val tokens: ColorTokenRepository,
    private val groups: TokenGroupRepository,
    private val reader: TokenComponentUsageReader,
) {
    /** Семейство (либо одно его состояние) или группа с подгруппами. */
    sealed interface Target {
        /** Семейство по идентификатору любого члена и необязательному состоянию. */
        data class Family(
            /** Идентификатор члена семейства. */
            val tokenId: UUID,
            /** Суффикс состояния или `null` для всего семейства. */
            val state: String?,
        ) : Target

        /** Группа или подгруппа. */
        data class Group(
            /** Идентификатор удаляемого узла дерева. */
            val groupId: UUID,
        ) : Target
    }

    /** Ищет ссылки на весь набор удаляемых определений в той же версии дизайн-системы. */
    suspend fun execute(context: DsRequestContext, designSystemId: UUID, target: Target): DsResult<List<String>> {
        val allowed = policy.requireAll(context, ProjectScope.COMPONENT_VARIATIONS_READ, ProjectScope.TOKENS_READ)
        if (allowed is DsResult.Failure) return allowed
        return transactions.readOnly(context, ModelReadTarget(ModelReadTarget.Kind.DESIGN_SYSTEM, designSystemId)) {
            if (!groups.accessible(context.projectId, designSystemId)) {
                return@readOnly DsResult.Failure(DsFailure.NotFound)
            }
            val members = when (target) {
                is Target.Group -> {
                    val group = groups.find(designSystemId, target.groupId)
                        ?: return@readOnly DsResult.Failure(DsFailure.NotFound)
                    val children = groups.list(designSystemId, group.kind).filter { it.parentId == group.id }
                    tokens.placedIn(designSystemId, children.map { it.id } + group.id).associate { it.name to it.id }
                }
                is Target.Family -> {
                    val found = tokens.family(designSystemId, target.tokenId).storedOrFailure(target.tokenId)
                    when (found) {
                        is DsResult.Failure -> return@readOnly found
                        is DsResult.Success -> found.value.members.filterKeys { name ->
                            target.state == null ||
                                name.substringAfterLast('.') == "${found.value.family.name}-${target.state}"
                        }.ifEmpty { return@readOnly DsResult.Failure(DsFailure.NotFound) }
                    }
                }
            }
            DsResult.Success(reader.components(designSystemId, members))
        }
    }
}
