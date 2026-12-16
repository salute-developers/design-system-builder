package com.dsbuilder.ds.components.di

import com.dsbuilder.ds.components.application.PreviewPublicationPolicy
import com.dsbuilder.ds.components.application.PreviewPullRequestStatus
import com.dsbuilder.ds.components.data.GithubPreviewPullRequestStatus
import org.koin.dsl.module
import org.koin.dsl.onClose

/** Привязывает настройки издателя CI и источник статуса PR. */
fun previewPublicationModule(subject: String?, environment: String?, githubToken: String?) = module {
    single { PreviewPublicationPolicy(subject, environment) }
    single<PreviewPullRequestStatus> {
        GithubPreviewPullRequestStatus(githubToken)
    } onClose { (it as? AutoCloseable)?.close() }
}
