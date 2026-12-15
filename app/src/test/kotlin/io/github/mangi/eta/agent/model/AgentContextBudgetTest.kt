package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentContextBudgetTest {

    private fun config(window: Int?, maxOutput: Int? = null) = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid",
        apiKey = "fixture",
        model = "fixture",
        systemPrompt = "固定约束",
        contextWindow = window,
        maxOutputTokens = maxOutput,
    )

    @Test
    fun unknownWindowYieldsNoUsableBudgetAndNoInventedNumbers() {
        val budget = AgentContextBudget.compute(config(null), emptyList(), listOf(AgentMessage.userText("你好")))
        assertNull(budget.windowTokens)
        assertNull(budget.usableTokens)
        assertNull(budget.safetyMarginTokens)
        assertEquals(AgentContextBudget.SOURCE_UNKNOWN, budget.windowSource)
        assertEquals(AgentContextBudget.SOURCE_UNKNOWN, budget.usableSource)
    }

    @Test
    fun usableBudgetSubtractsDeclaredReserveAndLocalEstimates() {
        val tools = listOf(
            AgentToolDefinition.of("t1", "说明".repeat(50), org.json.JSONObject().put("type", "object")),
        )
        val budget = AgentContextBudget.compute(
            config(window = 100_000, maxOutput = 8_000),
            tools,
            listOf(AgentMessage.userText("你好")),
        )
        assertEquals(100_000, budget.windowTokens)
        assertEquals(8_000, budget.outputReserveTokens)
        assertEquals(5_000, budget.safetyMarginTokens)
        assertTrue((budget.toolOverheadTokens ?: 0) > 0)
        val expected = 100_000 - 8_000 - 5_000 - (budget.toolOverheadTokens ?: 0)
        assertEquals(expected, budget.usableTokens)
        assertEquals(AgentContextBudget.SOURCE_ESTIMATE, budget.usableSource)
    }

    @Test
    fun imagesContributeAMultimodalEstimateInsteadOfBeingIgnored() {
        val withImage = AgentMessage.User(
            parts = listOf(
                AgentUserContentPart.Text("看图"),
                AgentUserContentPart.Image(reference = "data:image/png;base64,AAAA", mimeType = "image/png"),
            ),
        )
        val budget = AgentContextBudget.compute(config(window = 100_000), emptyList(), listOf(withImage))
        assertEquals(1_000, budget.multimodalOverheadTokens)
        assertEquals(100_000 - 5_000 - 1_000, budget.usableTokens)
    }

    @Test
    fun missingOutputDeclarationLeavesReserveUnknownRatherThanGuessing() {
        val budget = AgentContextBudget.compute(config(window = 50_000, maxOutput = null), emptyList(), emptyList())
        assertNull(budget.outputReserveTokens)
        assertEquals(50_000 - 2_500, budget.usableTokens)
    }
}
