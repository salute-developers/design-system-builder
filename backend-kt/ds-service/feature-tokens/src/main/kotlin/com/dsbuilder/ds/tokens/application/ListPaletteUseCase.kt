package com.dsbuilder.ds.tokens.application

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.tokens.domain.PaletteColorSpace
import com.dsbuilder.ds.tokens.domain.PaletteEntry

/** Lists globally readable palette entries in the requested color space. */
class ListPaletteUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: PaletteRepository,
    private val oklchRepository: OklchPaletteRepository,
) {
    /** HEX — прежнее чтение `palette`, OKLCH — палитра дизайнеров; право одно — `tokens:read`. */
    suspend fun execute(
        context: DsRequestContext,
        colorSpace: PaletteColorSpace = PaletteColorSpace.HEX,
    ): DsResult<List<PaletteEntry>> {
        policy.require(context, ProjectScope.TOKENS_READ).valueOr { return it }
        return transactions.readOnly(context) {
            DsResult.Success(
                when (colorSpace) {
                    PaletteColorSpace.HEX -> repository.list()
                    PaletteColorSpace.OKLCH -> oklchRepository.list()
                },
            )
        }
    }
}
