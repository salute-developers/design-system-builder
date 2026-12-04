package com.dsbuilder.frontend.plugin.androidstudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.dsbuilder.frontend.feature.projects.application.Project
import com.dsbuilder.frontend.feature.projects.application.ProjectsReadErrorCode
import com.dsbuilder.frontend.feature.projects.application.ProjectsReadResult
import com.dsbuilder.frontend.feature.theme.application.DesignSystemTenant
import com.dsbuilder.frontend.feature.theme.application.DesignSystemTenantsErrorCode
import com.dsbuilder.frontend.feature.theme.application.DesignSystemTenantsResult
import com.dsbuilder.frontend.feature.theme.application.TokenCodeReferenceResult
import com.dsbuilder.frontend.plugin.androidstudio.api.SessionExpiredException
import com.dsbuilder.frontend.plugin.androidstudio.preview.JcefRuntimeUnavailableException
import com.dsbuilder.frontend.plugin.androidstudio.tokens.DesignSystem
import com.dsbuilder.frontend.plugin.androidstudio.tokens.GetDesignSystemTokensUseCase
import com.dsbuilder.frontend.plugin.androidstudio.tokens.ListDesignSystemsUseCase
import com.dsbuilder.frontend.plugin.androidstudio.tokens.TokenMode
import com.sdds.compose.uikit.Button
import com.sdds.compose.uikit.Text
import com.sdds.serv.styles.basicbutton.BasicButtonStyles
import com.sdds.serv.styles.basicbutton.style
import com.sdds.serv.styles.iconbutton.style
import com.sdds.serv.styles.tooltip.style
import com.sdds.serv.theme.SddsServTheme

/**
 * Шаг просмотра: проект → дизайн-система → tenant → список токенов. Платформы нет — плагин только
 * для Android, см. [TOKENS_PLATFORM]. Шаг выбора tenant авто-пропускается при единственном варианте, как и остальные (см. [goTo] ниже).
 * Локальное состояние — приложение маленькое, отдельный слой ViewModel/StateFlow не оправдан.
 */
internal sealed interface Step {
    data object PickProject : Step
    data class PickDesignSystem(val project: Project) : Step
    data class PickTenant(val project: Project, val designSystem: DesignSystem) : Step
    data class ShowTokens(val project: Project, val designSystem: DesignSystem, val tenant: DesignSystemTenant) : Step
}

internal enum class CatalogSection(val label: String) {
    TOKENS("Токены"),
    COMPONENTS("Компоненты"),
}

/**
 * Полный путь выбора для крошек: подпись выбранного элемента и шаг, на который он возвращает
 * (тот, где этот элемент выбирался). Авто-выбранные шаги в путь попадают, но не в историю.
 */
/**
 * Состояние навигации главного экрана. Живёт вне композиции — у tool window, а не у `remember`:
 * при сворачивании панели `ComposePanel` сбрасывает композицию, и без этого пользователь
 * возвращался бы на первый шаг вместо экрана, на котором ушёл (например списка токенов).
 */
public class MainScreenState {
    internal var section: CatalogSection by mutableStateOf(CatalogSection.TOKENS)
    internal var components = ComponentsState()
    internal var step: Step by mutableStateOf(Step.PickProject)
    internal val history: SnapshotStateList<Step> = mutableStateListOf()
    internal var tokenMode: TokenMode by mutableStateOf(TokenMode.LIGHT)
    internal var tokenTabIndex: Int by mutableIntStateOf(0)
    internal var tokenQuery: String by mutableStateOf("")

    /** Возвращает навигацию к выбору проекта (после выхода или истёкшей сессии). */
    public fun reset() {
        section = CatalogSection.TOKENS
        components = ComponentsState()
        step = Step.PickProject
        history.clear()
        tokenMode = TokenMode.LIGHT
        tokenTabIndex = 0
        tokenQuery = ""
    }
}

internal enum class LoadFailureKind { GENERAL, JCEF_RUNTIME }

internal sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Loaded<T>(val value: T) : LoadState<T>
    data class Failed(
        val message: String,
        val isSessionExpired: Boolean = false,
        val kind: LoadFailureKind = LoadFailureKind.GENERAL,
    ) : LoadState<Nothing>
}

/**
 * Экран, который пользователь видит после успешного входа: read-only просмотр проектов,
 * дизайн-систем и токенов. Ничего не пишет в проект пользователя и не генерирует код.
 */
@Composable
public fun MainScreen(
    state: MainScreenState,
    listProjects: suspend () -> ProjectsReadResult,
    listDesignSystems: ListDesignSystemsUseCase,
    listTenants: suspend (projectId: String, designSystemId: String) -> DesignSystemTenantsResult,
    getTokenCodeReference: suspend (projectId: String, designSystemId: String, tokenName: String, mode: String) ->
    TokenCodeReferenceResult,
    getDesignSystemTokens: GetDesignSystemTokensUseCase,
    onSessionExpired: () -> Unit,
    modifier: Modifier = Modifier,
    toolbarActions: @Composable () -> Unit = {},
) {
    val history = state.history

    // Пропускаем шаг в историю (`replaceCurrent`), когда переход выбран автоматически —
    // единственный доступный вариант не должен оставлять в хлебных крошках шаг, который
    // пользователь на самом деле не выбирал (см. авто-переход при единственном проекте ниже).
    fun goTo(next: Step, replaceCurrent: Boolean = false) {
        if (!replaceCurrent) history.add(state.step)
        // Стартовый режим всегда светлый, независимо от темы IDE; дальше переключается явно.
        if (next is Step.ShowTokens) {
            state.section = CatalogSection.TOKENS
            state.components = ComponentsState()
            state.tokenMode = TokenMode.LIGHT
            state.tokenTabIndex = 0
            state.tokenQuery = ""
        }
        state.step = next
    }

    fun goToBreadcrumb(target: Step) {
        val index = history.indexOf(target)
        if (index < 0) return
        state.step = target
        while (history.size > index) history.removeAt(history.lastIndex)
    }

    Column(modifier.fillMaxSize()) {
        MainScreenToolbar(state, ::goToBreadcrumb, toolbarActions)
        Breadcrumbs(path = state.step.path(), history = history, onSelect = ::goToBreadcrumb)

        when (val currentStep = state.step) {
            is Step.PickProject ->
                ProjectStep(listProjects, onSessionExpired) { project, autoSelected ->
                    goTo(Step.PickDesignSystem(project), replaceCurrent = autoSelected)
                }

            is Step.PickDesignSystem ->
                DesignSystemStep(
                    listDesignSystems,
                    currentStep.project,
                    onSessionExpired,
                ) { designSystem, autoSelected ->
                    goTo(Step.PickTenant(currentStep.project, designSystem), replaceCurrent = autoSelected)
                }

            is Step.PickTenant ->
                TenantStep(
                    listTenants,
                    currentStep.project,
                    currentStep.designSystem,
                    onSessionExpired,
                ) { tenant, autoSelected ->
                    goTo(
                        Step.ShowTokens(currentStep.project, currentStep.designSystem, tenant),
                        replaceCurrent = autoSelected,
                    )
                }

            is Step.ShowTokens -> DesignSystemSection(
                currentStep,
                state,
                getDesignSystemTokens,
                getTokenCodeReference,
                onSessionExpired,
            )
        }
    }
}

@Composable
private fun DesignSystemSection(
    currentStep: Step.ShowTokens,
    state: MainScreenState,
    getDesignSystemTokens: GetDesignSystemTokensUseCase,
    getTokenCodeReference: suspend (String, String, String, String) -> TokenCodeReferenceResult,
    onSessionExpired: () -> Unit,
) {
    FilterSegment(
        items = CatalogSection.entries,
        selectedIndex = CatalogSection.entries.indexOf(state.section),
        label = { it.label },
        onSelect = { state.section = CatalogSection.entries[it] },
        modifier = Modifier.padding(SddsServTheme.spacing.spacing4x),
    )
    if (state.section == CatalogSection.TOKENS) {
        TokensStep(
            getDesignSystemTokens,
            currentStep.project,
            currentStep.designSystem,
            currentStep.tenant,
            state,
            getTokenCodeReference,
            onSessionExpired,
        )
    } else {
        ComponentsStep(
            projectId = currentStep.project.id,
            designSystemId = currentStep.designSystem.id,
            tenantId = currentStep.tenant.id,
            state = state.components,
            onSessionExpired = onSessionExpired,
        )
    }
}

@Composable
private fun ProjectStep(
    listProjects: suspend () -> ProjectsReadResult,
    onSessionExpired: () -> Unit,
    onSelect: (Project, autoSelected: Boolean) -> Unit,
) {
    var state by remember { mutableStateOf<LoadState<List<Project>>>(LoadState.Loading) }

    LaunchedEffect(Unit) {
        state = when (val result = listProjects()) {
            is ProjectsReadResult.Success -> LoadState.Loaded(result.projects)
            is ProjectsReadResult.Failed -> LoadState.Failed(
                result.message,
                isSessionExpired = result.code == ProjectsReadErrorCode.AUTH_REQUIRED,
            )
        }
    }

    val current = state
    if (current is LoadState.Loaded && current.value.size == 1) {
        // Единственный доступный проект не требует явного выбора — выбираем его сразу и не
        // засоряем хлебные крошки шагом без реальной альтернативы.
        LaunchedEffect(current.value) { onSelect(current.value.single(), true) }
    }

    when (current) {
        is LoadState.Loading -> LoadingText("Загружаем проекты…")
        is LoadState.Failed ->
            ErrorText(current.message, onLoginClick = if (current.isSessionExpired) onSessionExpired else null)
        is LoadState.Loaded -> when {
            current.value.isEmpty() -> EmptyProjectsState()
            current.value.size == 1 -> LoadingText("Загружаем проекты…")
            else -> PickerList(
                items = current.value,
                label = { it.name },
                sublabel = { it.description },
                onSelect = { onSelect(it, false) },
            )
        }
    }
}

@Composable
private fun DesignSystemStep(
    listDesignSystems: ListDesignSystemsUseCase,
    project: Project,
    onSessionExpired: () -> Unit,
    onSelect: (DesignSystem, autoSelected: Boolean) -> Unit,
) {
    var state by remember(project) { mutableStateOf<LoadState<List<DesignSystem>>>(LoadState.Loading) }

    LaunchedEffect(project) {
        state = runCatchingLoad { listDesignSystems.execute(project.id) }
    }

    val current = state
    if (current is LoadState.Loaded && current.value.size == 1) {
        LaunchedEffect(current.value) { onSelect(current.value.single(), true) }
    }

    when (current) {
        is LoadState.Loading -> LoadingText("Загружаем дизайн-системы…")
        is LoadState.Failed ->
            ErrorText(current.message, onLoginClick = if (current.isSessionExpired) onSessionExpired else null)
        is LoadState.Loaded -> when {
            current.value.size == 1 -> LoadingText("Загружаем дизайн-системы…")
            else -> PickerList(items = current.value, label = { it.name }, onSelect = { onSelect(it, false) })
        }
    }
}

@Composable
private fun TenantStep(
    listTenants: suspend (projectId: String, designSystemId: String) -> DesignSystemTenantsResult,
    project: Project,
    designSystem: DesignSystem,
    onSessionExpired: () -> Unit,
    onSelect: (DesignSystemTenant, autoSelected: Boolean) -> Unit,
) {
    var state by remember(
        project,
        designSystem,
    ) { mutableStateOf<LoadState<List<DesignSystemTenant>>>(LoadState.Loading) }

    LaunchedEffect(project, designSystem) {
        state = when (val result = listTenants(project.id, designSystem.id)) {
            is DesignSystemTenantsResult.Success -> LoadState.Loaded(result.tenants)
            is DesignSystemTenantsResult.Failed -> LoadState.Failed(
                result.message,
                isSessionExpired = result.code == DesignSystemTenantsErrorCode.AUTH_REQUIRED,
            )
        }
    }

    val current = state
    if (current is LoadState.Loaded && current.value.size == 1) {
        // Единственный tenant — дефолт: пикер не показываем, как и для единственного проекта/ДС.
        LaunchedEffect(current.value) { onSelect(current.value.single(), true) }
    }

    when (current) {
        is LoadState.Loading -> LoadingText("Загружаем tenant…")
        is LoadState.Failed ->
            ErrorText(current.message, onLoginClick = if (current.isSessionExpired) onSessionExpired else null)
        is LoadState.Loaded -> when {
            current.value.isEmpty() -> ErrorText("У дизайн-системы нет доступных tenant.")
            current.value.size == 1 -> LoadingText("Загружаем tenant…")
            else -> PickerList(
                items = current.value,
                label = { it.name },
                sublabel = { it.description },
                onSelect = { onSelect(it, false) },
            )
        }
    }
}

@Suppress("TooGenericExceptionCaught")
internal suspend fun <T> runCatchingLoad(block: suspend () -> T): LoadState<T> = try {
    LoadState.Loaded(block())
} catch (exception: kotlinx.coroutines.CancellationException) {
    throw exception
} catch (exception: JcefRuntimeUnavailableException) {
    LoadState.Failed(exception.message.orEmpty(), kind = LoadFailureKind.JCEF_RUNTIME)
} catch (exception: SessionExpiredException) {
    LoadState.Failed(exception.message ?: "Сессия истекла.", isSessionExpired = true)
} catch (exception: Exception) {
    LoadState.Failed(exception.message ?: "Не удалось загрузить данные.")
}

@Composable
internal fun LoadingText(text: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            textColor = SddsServTheme.colors.textDefaultSecondary,
            style = SddsServTheme.typography.bodyMNormal,
        )
    }
}

@Composable
internal fun ErrorText(message: String, onLoginClick: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(SddsServTheme.spacing.spacing6x),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            textColor = SddsServTheme.colors.textDefaultNegative,
            style = SddsServTheme.typography.bodyMNormal,
        )
        if (onLoginClick != null) {
            Spacer(Modifier.height(SddsServTheme.spacing.spacing4x))
            Button(
                label = "Войти",
                onClick = onLoginClick,
                style = BasicButtonStyles.BasicButtonLAccent.style(),
            )
        }
    }
}
