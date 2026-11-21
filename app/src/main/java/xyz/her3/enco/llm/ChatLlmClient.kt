package xyz.her3.enco.llm

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonPrimitive
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole

internal class ChatLlmClient(
    private val config: ModelConfig,
    private val client: ChatClient = ChatClient(),
) : LlmClient {
    // #region debug-point A:model-reply
    override fun stream(messages: List<LlmMessage>): Flow<String> {
        val system =
            messages
                .firstOrNull { it.role == LlmRole.SYSTEM }
                ?.parts
                ?.filterIsInstance<LlmPart.Text>()
                ?.joinToString("\n") { it.text }
                .orEmpty()
        val kind =
            when {
                system.startsWith("你是 enco 的手机操作者") -> "operator"
                system.startsWith("你负责核验 enco 的手机任务结果") -> "result"
                else -> null
            }
        if (kind == null) return client.streamLlm(config, messages)
        return flow {
            val reply = StringBuilder()
            client.streamLlm(config, messages).collect { chunk ->
                reply.append(chunk)
                emit(chunk)
            }
            val encoded = JsonPrimitive(reply.toString()).toString()
            Log.i(
                "enco.agent",
                "[DEBUG] sessionId=app-invalid-action runId=pre-fix hypothesisId=A location=ChatLlmClient.stream " +
                    "msg=model_reply data={\"kind\":\"$kind\",\"length\":${reply.length},\"reply\":$encoded}",
            )
        }
    }
    // #endregion
}
