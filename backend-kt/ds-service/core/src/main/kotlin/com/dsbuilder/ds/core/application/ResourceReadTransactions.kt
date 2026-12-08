package com.dsbuilder.ds.core.application

import java.util.UUID

/** Разрешает границу дизайн-системы и передаёт выбранный контекст в ту же read-only транзакцию. */
suspend fun <T> TransactionRunner.readDesignSystem(
    context: DsRequestContext,
    designSystemId: UUID,
    block: suspend (DsRequestContext) -> DsResult<T>,
): DsResult<T> = readOnly(context, ModelReadTarget(ModelReadTarget.Kind.DESIGN_SYSTEM, designSystemId), block)

/** Разрешает границу токена и передаёт выбранный контекст в ту же read-only транзакцию. */
suspend fun <T> TransactionRunner.readToken(
    context: DsRequestContext,
    tokenId: UUID,
    block: suspend (DsRequestContext) -> DsResult<T>,
): DsResult<T> = readOnly(context, ModelReadTarget(ModelReadTarget.Kind.TOKEN, tokenId), block)

/** Разрешает границу темы и передаёт выбранный контекст в ту же read-only транзакцию. */
suspend fun <T> TransactionRunner.readTenant(
    context: DsRequestContext,
    tenantId: UUID,
    block: suspend (DsRequestContext) -> DsResult<T>,
): DsResult<T> = readOnly(context, ModelReadTarget(ModelReadTarget.Kind.TENANT, tenantId), block)

/** Разрешает границу вида компонента и передаёт выбранный контекст в ту же read-only транзакцию. */
suspend fun <T> TransactionRunner.readAppearance(
    context: DsRequestContext,
    appearanceId: UUID,
    block: suspend (DsRequestContext) -> DsResult<T>,
): DsResult<T> = readOnly(context, ModelReadTarget(ModelReadTarget.Kind.APPEARANCE, appearanceId), block)

/** Разрешает границу истории публикаций дизайн-системы и передаёт выбранный контекст в ту же read-only транзакцию. */
suspend fun <T> TransactionRunner.readVersionHistory(
    context: DsRequestContext,
    designSystemId: UUID,
    block: suspend (DsRequestContext) -> DsResult<T>,
): DsResult<T> = readOnly(context, ModelReadTarget(ModelReadTarget.Kind.VERSION_HISTORY, designSystemId), block)
