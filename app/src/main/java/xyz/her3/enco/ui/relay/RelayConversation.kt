package xyz.her3.enco.ui.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.her3.enco.R
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.ui.chat.ChatBubble

/**
 * 一条电脑对话的内容：消息和电脑处理过程按时间排成一条流。
 * 聊天页和转交页共用它，两处看到的是同一个界面。
 */
@Composable
internal fun RelayConversation(
    state: RelayState,
    modifier: Modifier = Modifier,
    onRespond: (RelayInteraction, kotlinx.serialization.json.JsonObject) -> Unit,
    onSave: (RelayFile) -> Unit,
    onOlder: (() -> Unit)? = null,
) {
    // 在 LazyColumn 之外计算：列表的内容 lambda 不是可组合作用域，不能调用 remember。
    val flow =
        remember(state.messages, state.tasks) {
            buildList {
                state.messages.forEach { add(FlowItem.Message(it)) }
                state.tasks.forEach { add(FlowItem.Task(it)) }
            }.sortedWith(compareBy({ it.sortKey }, { it.order }))
        }
    LazyColumn(
        modifier.fillMaxWidth(),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 13.dp),
    ) {
        items(flow.asReversed(), key = { it.key }) { item ->
            when (item) {
                is FlowItem.Message -> {
                    ChatBubble(item.message.content, user = item.message.role == "user")
                }

                is FlowItem.Task -> {
                    // 电脑处理这条消息的过程：状态、进度和结果文件。
                    RelayTaskProcess(item.task, state.events[item.task.id].orEmpty(), state.busy, onSave)
                    // 电脑需要手机回答的提问和审批，紧跟着这个过程显示。
                    state.interactions.filter { it.taskId == item.task.id }.forEach { interaction ->
                        RelayInteractionCard(interaction, state.busy) { response -> onRespond(interaction, response) }
                    }
                }
            }
        }
        if (state.hasOlder && onOlder != null) {
            item { RelayAction(R.string.relay_older, !state.busy, onClick = onOlder) }
        }
    }
}
