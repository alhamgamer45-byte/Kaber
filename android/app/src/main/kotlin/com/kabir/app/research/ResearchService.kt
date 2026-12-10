package com.kabir.app.research

import com.kabir.app.ai.BackendClient
import com.kabir.core.InfoGateway
import com.kabir.core.Outcome
import com.kabir.core.Report
import com.kabir.core.ResearchMode

/** Live information only; independent from device control. */
class ResearchService(
    private val client: () -> BackendClient?,
    private val onReport: (Report) -> Unit,
    private val briefingProvider: suspend (Boolean) -> Outcome = { Outcome.failure("The daily briefing isn't available.") },
) : InfoGateway {
    override suspend fun briefing(speak: Boolean): Outcome = briefingProvider(speak)

    override suspend fun weather(place: String): Outcome = call { Outcome.success(it.weather(place)) }

    override suspend fun research(topic: String, mode: ResearchMode): Outcome = call {
        val report = it.research(topic, mode.name.lowercase())
        onReport(report)
        Outcome.success("The report is on screen with ${report.sources.size} sources. Overview: ${report.overview.take(600)}")
    }

    private suspend fun call(block: suspend (BackendClient) -> Outcome): Outcome {
        val backend = client() ?: return Outcome.failure("Set the server address and token in Settings first.")
        return try {
            block(backend)
        } catch (e: com.kabir.app.ai.BackendException) {
            Outcome.failure(e.message ?: "The research service failed.")
        }
    }
}
