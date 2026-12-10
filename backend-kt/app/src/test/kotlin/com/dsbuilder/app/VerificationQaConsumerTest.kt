package com.dsbuilder.app

import kotlin.test.Test
import kotlin.test.assertTrue

class VerificationQaConsumerTest {
    @Test
    fun downstreamFailureIsExecuted() {
        assertTrue(
            System.getenv("GITHUB_HEAD_REF") != "qa/verification-229-negative",
            "injected downstream QA failure",
        )
    }
}
