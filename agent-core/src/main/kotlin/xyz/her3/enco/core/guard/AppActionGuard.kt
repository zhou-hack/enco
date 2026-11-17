package xyz.her3.enco.core.guard

import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement

enum class AppActionDecision { ALLOW, REVIEW, TAKE_OVER, INVALID }

object AppActionGuard {
    private val protectedAction =
        Regex(
            """付款|支付|轉帳|转账|轉賬|下[单單]|密码|密碼|验证码|驗證碼|通行密钥|通行金鑰|授權|授权|\b(?:pay|checkout|password|passcode|passkey|otp|grant permission)\b|verification code""",
            RegexOption.IGNORE_CASE,
        )
    private val protectedField = Regex("""密码|密碼|验证码|驗證碼|password|passcode|verification code|\botp\b|\bpin\b""", RegexOption.IGNORE_CASE)
    private val forbiddenGoal = Regex("抢课|搶課|刷课|刷課|代签[到名]|代簽到|批量刷量|抢购|搶購")
    private val transactionGoal =
        Regex(
            """(?:确认|確認|完成|自动|自動|帮我|幫我|给.+|給.+)(?:付款|支付|付钱|付錢|转账|轉帳|下[单單]|购买|購買)|\b(?:pay|purchase|transfer money)\b""",
            RegexOption.IGNORE_CASE,
        )
    private val credentialGoal =
        Regex("""(?:输入|輸入|填写|填寫|粘贴|貼上|提交).{0,10}(?:密码|密碼|验证码|驗證碼|password|passcode|otp)""", RegexOption.IGNORE_CASE)
    private val navigation =
        setOf(
            "首页",
            "首頁",
            "主頁",
            "主页",
            "首页标签",
            "home",
            "返回",
            "上一页",
            "上一頁",
            "back",
            "navigate up",
            "搜索",
            "搜尋",
            "搜尋和探索",
            "搜索和探索",
            "搜尋與探索",
            "search",
            "search and explore",
            "explore",
            "探索",
            "收件箱",
            "收件匣",
            "inbox",
            "messages",
            "私信",
            "訊息",
            "消息",
            "通知",
            "notifications",
            "个人主页",
            "個人檔案",
            "profile",
            "reels",
            "accounts",
            "帳號",
            "帐号",
            "people",
        )
    private val inputHint = Regex("搜索|搜尋|search|輸入訊息|输入消息|撰寫訊息|撰写消息|write a message|message…", RegexOption.IGNORE_CASE)

    fun prohibited(goal: String): Boolean =
        forbiddenGoal.containsMatchIn(goal) || transactionGoal.containsMatchIn(goal) || credentialGoal.containsMatchIn(goal)

    fun protectedScreen(screen: Observation): Boolean =
        screen.requiresTakeover ||
            screen.rawNodes.any { node ->
                node.visible && (
                    node.password || (
                        node.canEdit && listOfNotNull(node.hintText, node.contentDescription).any(protectedField::containsMatchIn)
                    )
                )
            } || (screen.elements.any { it.canEdit } && screen.elements.any { protectedField.containsMatchIn(it.label) })

    fun decide(
        screen: Observation,
        action: Action,
    ): AppActionDecision {
        if (protectedScreen(screen)) return AppActionDecision.TAKE_OVER
        val target = target(screen, action)
        if (target != null && relatedTargets(screen, target).any { protectedAction.containsMatchIn(it.label) }) {
            return AppActionDecision.TAKE_OVER
        }
        return when (action) {
            is Action.Tap -> {
                if (target?.canTap != true) {
                    AppActionDecision.INVALID
                } else if (target.label.trim().lowercase() in navigation) {
                    AppActionDecision.ALLOW
                } else {
                    AppActionDecision.REVIEW
                }
            }

            is Action.Type -> {
                if (target?.canEdit != true) {
                    AppActionDecision.INVALID
                } else if (!action.submit && inputHint.containsMatchIn(target.label)) {
                    AppActionDecision.ALLOW
                } else {
                    AppActionDecision.REVIEW
                }
            }

            is Action.Scroll -> {
                val supported = if (action.forward) target?.canScrollForward else target?.canScrollBackward
                if (supported == true) AppActionDecision.ALLOW else AppActionDecision.INVALID
            }

            is Action.Swipe -> {
                if (action.target != null && target == null) AppActionDecision.INVALID else AppActionDecision.REVIEW
            }

            is Action.LongPress -> {
                if (target?.canLongPress == true) AppActionDecision.REVIEW else AppActionDecision.INVALID
            }

            is Action.TapAt, is Action.LongPressAt -> {
                if (screen.screenshot == null) AppActionDecision.INVALID else AppActionDecision.REVIEW
            }

            Action.Back, is Action.Wait -> {
                AppActionDecision.ALLOW
            }

            else -> {
                AppActionDecision.INVALID
            }
        }
    }

    fun target(
        screen: Observation,
        action: Action,
    ): ScreenElement? {
        val id =
            when (action) {
                is Action.Tap -> action.target
                is Action.Type -> action.target
                is Action.Scroll -> action.target
                is Action.Swipe -> action.target
                is Action.LongPress -> action.target
                else -> null
            }
        if (id != null) return screen.elements.firstOrNull { it.id == id }
        val point =
            when (action) {
                is Action.TapAt -> action.x to action.y
                is Action.LongPressAt -> action.x to action.y
                else -> return null
            }
        return screen.elements
            .filter {
                val box = it.bounds ?: return@filter false
                point.first in box.left..box.right && point.second in box.top..box.bottom
            }.minByOrNull { element ->
                val box = checkNotNull(element.bounds)
                (box.right - box.left) * (box.bottom - box.top)
            }
    }

    private fun relatedTargets(
        screen: Observation,
        target: ScreenElement,
    ): List<ScreenElement> = if (target.nodePath == null) listOf(target) else screen.elements.filter { it.nodePath == target.nodePath }
}
